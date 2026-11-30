
package ms_ordenes.ms_ordenes;

import ms_ordenes.ms_ordenes.security.Servicios;
import com.jayway.jsonpath.JsonPath;
import ms_ordenes.ms_ordenes.client.AccountsClient;
import ms_ordenes.ms_ordenes.client.CatalogClient;
import ms_ordenes.ms_ordenes.client.CatalogoDtos.Cotizacion;
import ms_ordenes.ms_ordenes.client.CatalogoDtos.Disponibilidad;
import ms_ordenes.ms_ordenes.client.CatalogoDtos.ItemSolicitado;
import ms_ordenes.ms_ordenes.client.CatalogoDtos.LineaCotizada;
import ms_ordenes.ms_ordenes.client.CatalogoDtos.RespuestaOperacion;
import ms_ordenes.ms_ordenes.client.CatalogoDtos.ResultadoOperacion;
import ms_ordenes.ms_ordenes.client.NotificacionesClient;
import ms_ordenes.ms_ordenes.exception.AccesoDenegadoException;
import ms_ordenes.ms_ordenes.exception.ServicioNoDisponibleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Lote 3 · Pruebas de punta a punta de Orders (HTTP -> Controller -> Service -> H2). CatalogClient y
 * NotificacionesClient se simulan (@MockitoBean): no se levantan otros MS.
 * SIN @Transactional a propósito: así los avisos "después del commit" se ejecutan de verdad. Cada test usa un
 * Cliente distinto (userId propio) para no mezclar datos.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OrdenesITTest {

    @Autowired
    private JdbcTemplate jdbc;

    private static final AtomicLong USUARIOS = new AtomicLong(5000);
    private static final String RETIRADO = "Este producto ya no se encuentra disponible.";

    /** Catálogo simulado: precio, descuento de promoción, stock y si está activo. */
    private record Prod(String nombre, String precio, String descuento, int stock, boolean activo) {
    }

    private static final Map<Long, Prod> CATALOGO = Map.of(
            1L, new Prod("Disco Rock", "10000", "0", 5, true),
            2L, new Prod("Juego Aventura", "5000", "500", 100, true),
            3L, new Prod("Disco Retirado", "8000", "0", 10, false),
            4L, new Prod("Disco Agotado", "7000", "0", 0, true));

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private CatalogClient catalog;
    @MockitoBean
    private NotificacionesClient notificaciones;
    /** Lote 5 (HU-78): simulado. Por defecto no lanza nada = cuenta ACTIVA (las pruebas anteriores no cambian). */
    @MockitoBean
    private AccountsClient cuentas;

    @BeforeEach
    void catalogoSimulado() {
        when(catalog.cotizar(anyList())).thenAnswer(inv -> cotizar(inv.getArgument(0)));
        when(catalog.disponibilidad(anyList())).thenAnswer(inv -> disponibilidad(inv.getArgument(0)));
        when(catalog.aplicarOperacion(anyString(), anyString(), anyString(), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.APLICADA, null));
    }

    private static Cotizacion cotizar(List<ItemSolicitado> items) {
        List<LineaCotizada> lineas = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal descuento = BigDecimal.ZERO;
        boolean todos = true;
        for (ItemSolicitado i : items) {
            Prod p = CATALOGO.get(i.productId());
            if (p == null || !p.activo()) {
                todos = false;
                lineas.add(new LineaCotizada(i.productId(), p == null ? null : p.nombre(), i.cantidad(), null, null, null,
                        BigDecimal.ZERO, null, false, p == null ? "Producto no encontrado" : RETIRADO));
                continue;
            }
            BigDecimal precio = new BigDecimal(p.precio());
            BigDecimal desc = new BigDecimal(p.descuento());
            BigDecimal fin = precio.subtract(desc);
            BigDecimal cant = BigDecimal.valueOf(i.cantidad());
            subtotal = subtotal.add(precio.multiply(cant));
            descuento = descuento.add(desc.multiply(cant));
            lineas.add(new LineaCotizada(i.productId(), p.nombre(), i.cantidad(), precio, desc, fin, fin.multiply(cant),
                    null, true, null));
        }
        return new Cotizacion(lineas, subtotal, descuento, subtotal.subtract(descuento), todos);
    }

    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método disponibilidad (disponibilidad).
    private static List<Disponibilidad> disponibilidad(List<ItemSolicitado> items) {
        return items.stream().map(i -> {
            Prod p = CATALOGO.get(i.productId());
            String d = p.stock() == 0 ? "AGOTADO" : p.stock() <= 5 ? "STOCK_CRITICO" : "DISPONIBLE";
            boolean alcanza = i.cantidad() <= p.stock();
            return new Disponibilidad(i.productId(), i.cantidad(), d, alcanza, p.activo() && alcanza);
        }).toList();
    }

    /** Disponibilidad simulada SIN stock para todo (para confirmar una falta de stock real). */
    private static List<Disponibilidad> sinStock(List<ItemSolicitado> items) {
        return items.stream().map(i -> new Disponibilidad(i.productId(), i.cantidad(), "AGOTADO", false, false)).toList();
    }

    /** Las primeras "normales" consultas responden con el catálogo; las siguientes, sin stock. */
    private void stockSeAgotaDespuesDe(int normales) {
        AtomicLong llamadas = new AtomicLong();
        when(catalog.disponibilidad(anyList())).thenAnswer(inv -> llamadas.incrementAndGet() <= normales
                ? disponibilidad(inv.getArgument(0)) : sinStock(inv.getArgument(0)));
    }

    // ===================== Ayudas =====================

    private static long nuevoCliente() {
        return USUARIOS.incrementAndGet();
    }

    private ResultActions como(String token, MockHttpServletRequestBuilder req) throws Exception {
        return mockMvc.perform(req.header("Authorization", token));
    }

    private ResultActions json(String token, MockHttpServletRequestBuilder req, String body) throws Exception {
        return como(token, req.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método agregar (agregar).
    private ResultActions agregar(long uid, long productId, int cantidad) throws Exception {
        return json(TestTokens.cliente(uid), post("/api/v1/cart/items"),
                "{\"productId\":" + productId + ",\"cantidad\":" + cantidad + "}");
    }

    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método entrega (entrega).
    private static String entrega(String metodo) {
        return metodo.equals("RETIRO_TIENDA")
                ? "{\"metodoEntrega\":\"RETIRO_TIENDA\",\"nombreReceptor\":\"Ana Pérez\",\"telefono\":\"+56912345678\"}"
                : "{\"metodoEntrega\":\"DESPACHO_DOMICILIO\",\"nombreReceptor\":\"Ana Pérez\",\"telefono\":\"+56912345678\","
                + "\"direccion\":\"Av. Siempre Viva 123\",\"comuna\":\"Santiago\",\"referencia\":\"\"}";
    }

    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método confirmar (confirmar).
    private ResultActions confirmar(long uid, String total, String resultado, String metodo) throws Exception {
        String res = resultado == null ? "" : ",\"resultadoSimulado\":\"" + resultado + "\"";
        return json(TestTokens.cliente(uid), post("/api/v1/checkout/confirm"),
                "{\"datosEntrega\":" + entrega(metodo) + ",\"metodoPago\":\"WEBPAY\"" + res + ",\"totalEsperado\":" + total + "}");
    }

    /** Compra aprobada de 2 unidades del producto 1 ($20.000). Devuelve el id del pedido. */
    private long pedidoConfirmado(long uid, String metodo) throws Exception {
        agregar(uid, 1, 2).andExpect(status().isOk());
        String totalEsperado = "DESPACHO_DOMICILIO".equals(metodo) ? "23990" : "20000";
        String r = confirmar(uid, totalEsperado, null, metodo).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(r, "$.pedido.id")).longValue();
    }

    private ResultActions cambiarEstado(long id, String estado, String motivo) throws Exception {
        String m = motivo == null ? "" : ",\"motivo\":\"" + motivo + "\"";
        return json(TestTokens.admin(), patch("/api/v1/admin/orders/" + id + "/status"), "{\"estado\":\"" + estado + "\"" + m + "}");
    }

    /** Reparación despachos: DESPACHADO solo se alcanza registrando el despacho (HU-33). */
    private ResultActions despachar(long id, String body) throws Exception {
        return json(TestTokens.admin(), post("/api/v1/admin/orders/" + id + "/dispatch"), body);
    }

    // ===================== Seguridad =====================

    @Test
    void sinToken_401() throws Exception {
        mockMvc.perform(get("/api/v1/cart")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/orders/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/orders")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
        mockMvc.perform(post("/api/v1/checkout/confirm").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void clienteEnRutasDeAdministrador_403() throws Exception {
        String cliente = TestTokens.cliente(nuevoCliente());
        como(cliente, get("/api/v1/admin/orders")).andExpect(status().isForbidden());
        json(cliente, patch("/api/v1/admin/orders/1/status"), "{\"estado\":\"CONFIRMADO\"}").andExpect(status().isForbidden());
        json(cliente, post("/api/v1/admin/orders/1/dispatch"), "{\"transportista\":\"X\"}").andExpect(status().isForbidden());
    }

    @Test
    void administradorNoPuedeComprarComoCliente() throws Exception {
        String admin = TestTokens.admin();
        como(admin, get("/api/v1/cart")).andExpect(status().isForbidden());
        como(admin, get("/api/v1/orders/me")).andExpect(status().isForbidden());
        como(admin, get("/api/v1/rewards/roulette")).andExpect(status().isForbidden());
    }

    /** T-09: un pedido ajeno se responde como inexistente; el dueño y el Administrador sí lo ven. */
    @Test
    void pedidoAjeno_404_yAccesoAutorizado() throws Exception {
        long dueno = nuevoCliente();
        long id = pedidoConfirmado(dueno, "DESPACHO_DOMICILIO");
        String otro = TestTokens.cliente(nuevoCliente());
        como(otro, get("/api/v1/orders/me/" + id)).andExpect(status().isNotFound());
        como(otro, get("/api/v1/orders/me/" + id + "/tracking")).andExpect(status().isNotFound());
        como(TestTokens.cliente(dueno), get("/api/v1/orders/me/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(dueno));
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id)).andExpect(status().isOk());
    }

    /** Lote 3: las rutas antiguas sin token ya no existen. */
    @Test
    void rutasAntiguasEliminadas() throws Exception {
        mockMvc.perform(get("/api/ordenes")).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/ordenes").contentType(MediaType.APPLICATION_JSON)
                .content("{\"idUsuario\":1,\"total\":1}")).andExpect(status().is4xxClientError());
        mockMvc.perform(patch("/api/ordenes/1/estado?estado=CANCELADO")).andExpect(status().is4xxClientError());
    }

    // ===================== Métodos publicados =====================

    @Test
    void metodosDeEntregaYPagoSonPublicos() throws Exception {
        mockMvc.perform(get("/api/v1/checkout/delivery-methods")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].codigo").value("RETIRO_TIENDA"))
                .andExpect(jsonPath("$[1].camposObligatorios", hasItem("direccion")));
        mockMvc.perform(get("/api/v1/checkout/payment-methods")).andExpect(status().isOk())
                .andExpect(jsonPath("$.simulacionAcademica").value(true))
                .andExpect(jsonPath("$.metodos.length()").value(2))
                .andExpect(jsonPath("$.resultadoPorDefecto").value("APROBADO"));
    }

    // ===================== Carrito =====================

    @Test
    void carritoRespetaStockYEstadoComercial() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 2).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(20000));
        agregar(uid, 1, 4).andExpect(status().isConflict());
        agregar(uid, 3, 1).andExpect(status().isConflict()).andExpect(jsonPath("$.mensaje").value(RETIRADO));
        agregar(uid, 4, 1).andExpect(status().isConflict()).andExpect(jsonPath("$.mensaje").value("El producto está agotado"));
        agregar(uid, 99, 1).andExpect(status().isNotFound());
        agregar(uid, 2, 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.descuento").value(1000))
                .andExpect(jsonPath("$.total").value(29000));
        como(TestTokens.cliente(uid), get("/api/v1/cart")).andExpect(status().isOk())
                .andExpect(jsonPath("$.cantidadProductos").value(2))
                .andExpect(jsonPath("$.items[0].cantidad").value(2))
                .andExpect(jsonPath("$.listoParaComprar").value(true));
    }

    @Test
    void cantidadCeroNoEliminaYQuitarEsAparte() throws Exception {
        long uid = nuevoCliente();
        String token = TestTokens.cliente(uid);
        agregar(uid, 2, 1).andExpect(status().isOk());
        json(token, patch("/api/v1/cart/items/2"), "{\"cantidad\":0}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores.cantidad").exists());
        json(token, patch("/api/v1/cart/items/2"), "{\"cantidad\":1.5}").andExpect(status().isBadRequest());
        json(token, patch("/api/v1/cart/items/2"), "{\"cantidad\":3}").andExpect(status().isOk())
                .andExpect(jsonPath("$.unidades").value(3));
        como(token, delete("/api/v1/cart/items/2")).andExpect(status().isOk()).andExpect(jsonPath("$.vacio").value(true));
        como(token, delete("/api/v1/cart/items/2")).andExpect(status().isNotFound());
        agregar(uid, 2, 1);
        como(token, delete("/api/v1/cart")).andExpect(status().isOk()).andExpect(jsonPath("$.vacio").value(true));
    }

    @Test
    void conCatalogCaidoSeVeElCarritoPeroNoSeAgrega() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 2, 1).andExpect(status().isOk());
        when(catalog.cotizar(anyList())).thenThrow(new ServicioNoDisponibleException("caído"));
        como(TestTokens.cliente(uid), get("/api/v1/cart")).andExpect(status().isOk())
                .andExpect(jsonPath("$.preciosActualizados").value(false))
                .andExpect(jsonPath("$.listoParaComprar").value(false));
        agregar(uid, 2, 1).andExpect(status().isServiceUnavailable());
    }

    // ===================== Checkout =====================

    @Test
    void datosDeEntregaSegunElMetodo_400() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 2, 1);
        String token = TestTokens.cliente(uid);
        json(token, post("/api/v1/checkout/validate"),
                "{\"datosEntrega\":{\"metodoEntrega\":\"RETIRO_TIENDA\",\"nombreReceptor\":\"Ana\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores['datosEntrega.telefono']").exists());
        json(token, post("/api/v1/checkout/validate"),
                "{\"datosEntrega\":{\"metodoEntrega\":\"DESPACHO_DOMICILIO\",\"nombreReceptor\":\"Ana\",\"telefono\":\"912345678\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores['datosEntrega.direccion']").exists())
                .andExpect(jsonPath("$.errores['datosEntrega.comuna']").exists());
        json(token, post("/api/v1/checkout/validate"),
                "{\"datosEntrega\":{\"metodoEntrega\":\"RETIRO_TIENDA\",\"nombreReceptor\":\"Ana\",\"telefono\":\"abc\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errores['datosEntrega.telefono']").exists());
        json(token, post("/api/v1/checkout/validate"), "{\"datosEntrega\":" + entrega("RETIRO_TIENDA") + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listo").value(true))
                .andExpect(jsonPath("$.total").value(4500))
                .andExpect(jsonPath("$.datosEntrega.direccion").doesNotExist());
    }

    @Test
    void validarConCarritoVacioNoPermiteAvanzar() throws Exception {
        json(TestTokens.cliente(nuevoCliente()), post("/api/v1/checkout/validate"), "{\"datosEntrega\":" + entrega("RETIRO_TIENDA") + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listo").value(false))
                .andExpect(jsonPath("$.problemas.carrito").exists());
    }

    @Test
    void compraAprobada_201_conTotalDelBackendYDescuentoIdempotente() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 2);
        String r = confirmar(uid, "23990", "APROBADO", "DESPACHO_DOMICILIO").andExpect(status().isCreated())
                .andExpect(jsonPath("$.pago.simulacionAcademica").value(true))
                .andExpect(jsonPath("$.pedido.estado").value("CONFIRMADO"))
                .andExpect(jsonPath("$.pedido.metodoPago").value("WEBPAY"))
                .andExpect(jsonPath("$.pedido.total").value(23990))
                .andExpect(jsonPath("$.pedido.items[0].precioUnitario").value(10000))
                .andExpect(jsonPath("$.pedido.datosEntrega.comuna").value("Santiago"))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(r, "$.pedido.id")).longValue();
        String numero = JsonPath.read(r, "$.pedido.numeroPedido");
        org.junit.jupiter.api.Assertions.assertEquals(String.format("PED-%06d", id), numero);
        verify(catalog).aplicarOperacion(eq("ORDERS-PEDIDO-" + id + "-VENTA"), anyString(), eq("SALIDA"), anyList());
        verify(notificaciones).notificar(eq("ORDERS-PEDIDO-" + id + "-CREADO"), eq(uid), eq("PEDIDO_CREADO"),
                anyString(), anyString(), eq(id));
        como(TestTokens.cliente(uid), get("/api/v1/cart")).andExpect(jsonPath("$.vacio").value(true));
    }

    @Test
    void pagoRechazado_402_sinPedidoNiStock() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 1);
        confirmar(uid, "10000", "RECHAZADO", "RETIRO_TIENDA").andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.mensaje").exists());
        verify(catalog, never()).aplicarOperacion(anyString(), anyString(), anyString(), anyList());
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(jsonPath("$.totalElementos").value(0));
        como(TestTokens.cliente(uid), get("/api/v1/cart")).andExpect(jsonPath("$.unidades").value(1));
    }

    @Test
    void totalDistinto_409_sinPedido() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 1);
        confirmar(uid, "1", null, "RETIRO_TIENDA").andExpect(status().isConflict())
                .andExpect(jsonPath("$.errores.totalEsperado").exists());
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(jsonPath("$.totalElementos").value(0));
    }

    @Test
    void catalogCaidoAlConfirmar_503_sinPedido() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 1);
        when(catalog.cotizar(anyList())).thenThrow(new ServicioNoDisponibleException("caído"));
        confirmar(uid, "10000", null, "RETIRO_TIENDA").andExpect(status().isServiceUnavailable());
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(jsonPath("$.totalElementos").value(0));
    }

    @Test
    void sinStockAlDescontar_409_pedidoCanceladoYCarritoRestaurado() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 2);
        stockSeAgotaDespuesDe(1);
        when(catalog.aplicarOperacion(anyString(), anyString(), eq("SALIDA"), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.CONFLICTO, "Stock insuficiente para el producto 1", 409));
        confirmar(uid, "20000", null, "RETIRO_TIENDA").andExpect(status().isConflict());
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(jsonPath("$.totalElementos").value(1))
                .andExpect(jsonPath("$.contenido[0].estado").value("CANCELADO"));
        como(TestTokens.cliente(uid), get("/api/v1/cart")).andExpect(jsonPath("$.unidades").value(2));
        verify(catalog, never()).aplicarOperacion(anyString(), anyString(), eq("ENTRADA"), anyList());
    }

    @Test
    void descuentoNoConfirmado_202_yAdminConfirmaConLaMismaOperacion() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 1);
        when(catalog.aplicarOperacion(anyString(), anyString(), anyString(), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.NO_CONFIRMADA, "caído"))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.APLICADA, null));
        String r = confirmar(uid, "10000", null, "RETIRO_TIENDA").andExpect(status().isAccepted())
                .andExpect(jsonPath("$.pedido.estado").value("PENDIENTE"))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(r, "$.pedido.id")).longValue();
        cambiarEstado(id, "CONFIRMADO", null).andExpect(status().isOk()).andExpect(jsonPath("$.estado").value("CONFIRMADO"));
        verify(catalog, times(2)).aplicarOperacion(eq("ORDERS-PEDIDO-" + id + "-VENTA"), anyString(), eq("SALIDA"), anyList());
    }

    @Test
    void dobleConfirmacionNoCreaDosPedidos() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 2, 1);
        confirmar(uid, "4500", null, "RETIRO_TIENDA").andExpect(status().isCreated());
        confirmar(uid, "4500", null, "RETIRO_TIENDA").andExpect(status().isConflict());
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(jsonPath("$.totalElementos").value(1));
    }

    // ===================== Administrador y seguimiento =====================

    @Test
    void flujoCompletoConDespachoYSeguimiento() throws Exception {
        long uid = nuevoCliente();
        long id = pedidoConfirmado(uid, "DESPACHO_DOMICILIO");
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isOk());
        json(TestTokens.admin(), post("/api/v1/admin/orders/" + id + "/dispatch"), "{\"transportista\":\"Chilexpress\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"))
                .andExpect(jsonPath("$.despacho.transportista").value("Chilexpress"));
        String numero = String.format("PED-%06d", id);
        como(TestTokens.cliente(uid), get("/api/v1/orders/me/" + numero + "/tracking")).andExpect(status().isOk())
                .andExpect(jsonPath("$.mensaje").value("Tu pedido va en camino"))
                .andExpect(jsonPath("$.pasos[3].actual").value(true))
                .andExpect(jsonPath("$.historial[0].usuarioResponsableId").doesNotExist());
        cambiarEstado(id, "ENTREGADO", null).andExpect(status().isOk());
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isConflict());
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id)).andExpect(jsonPath("$.historial.length()").value(5))
                .andExpect(jsonPath("$.historial[2].usuarioResponsableId").value(1));
        verify(notificaciones).notificar(eq("ORDERS-PEDIDO-" + id + "-DESPACHADO"), eq(uid), eq("PEDIDO_ACTUALIZADO"),
                anyString(), eq("Tu pedido va en camino (" + numero + ")"), eq(id));
    }

    @Test
    void cancelacionAdministrativaReponeStockUnaVez() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "RETIRO_TIENDA");
        cambiarEstado(id, "CANCELADO", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errores.motivo").exists());
        cambiarEstado(id, "CANCELADO", "Cliente sin respuesta").andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("CANCELADO"));
        cambiarEstado(id, "CANCELADO", "Otra vez").andExpect(status().isConflict());
        cambiarEstado(id, "DESPACHADO", null).andExpect(status().isConflict());
        verify(catalog, times(1)).aplicarOperacion(eq("ORDERS-PEDIDO-" + id + "-CANCELACION"), anyString(), eq("ENTRADA"), anyList());
    }

    @Test
    void cancelarPendienteSoloReponeSiElDescuentoSeAplico() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 2, 1);
        when(catalog.aplicarOperacion(anyString(), anyString(), anyString(), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.NO_CONFIRMADA, "caído"));
        String r = confirmar(uid, "4500", null, "RETIRO_TIENDA").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        long sinDescuento = ((Number) JsonPath.read(r, "$.pedido.id")).longValue();
        when(catalog.aplicarOperacion(anyString(), anyString(), eq("SALIDA"), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.CONFLICTO, "Stock insuficiente", 409));
        when(catalog.disponibilidad(anyList())).thenAnswer(inv -> sinStock(inv.getArgument(0)));
        cambiarEstado(sinDescuento, "CANCELADO", "Sin stock").andExpect(status().isOk());
        when(catalog.disponibilidad(anyList())).thenAnswer(inv -> disponibilidad(inv.getArgument(0)));
        verify(catalog, never()).aplicarOperacion(anyString(), anyString(), eq("ENTRADA"), anyList());

        long uid2 = nuevoCliente();
        agregar(uid2, 2, 1);
        when(catalog.aplicarOperacion(anyString(), anyString(), anyString(), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.NO_CONFIRMADA, "caído"))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.APLICADA, null));
        String r2 = confirmar(uid2, "4500", null, "RETIRO_TIENDA").andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        long conDescuento = ((Number) JsonPath.read(r2, "$.pedido.id")).longValue();
        cambiarEstado(conDescuento, "CANCELADO", "Cliente desistió").andExpect(status().isOk());
        verify(catalog, times(1)).aplicarOperacion(eq("ORDERS-PEDIDO-" + conDescuento + "-CANCELACION"), anyString(),
                eq("ENTRADA"), anyList());
    }

    @Test
    void despachadoNoSeCancela() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        cambiarEstado(id, "PREPARANDO", null);
        despachar(id, "{\"transportista\":\"Chilexpress\"}").andExpect(status().isOk());
        cambiarEstado(id, "CANCELADO", "Tarde").andExpect(status().isConflict());
        verify(catalog, never()).aplicarOperacion(anyString(), anyString(), eq("ENTRADA"), anyList());
    }

    @Test
    void correccionDeEntregaSoloAntesDelDespacho() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        json(TestTokens.admin(), patch("/api/v1/admin/orders/" + id + "/delivery-data"), "{\"telefono\":\"+56987654321\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datosEntrega.telefono").value("+56987654321"))
                .andExpect(jsonPath("$.historial[2].descripcion").value("Campos corregidos: telefono"));
        json(TestTokens.admin(), patch("/api/v1/admin/orders/" + id + "/delivery-data"), "{\"direccion\":\"\"}")
                .andExpect(status().isBadRequest());
        cambiarEstado(id, "PREPARANDO", null);
        despachar(id, "{\"transportista\":\"Chilexpress\"}").andExpect(status().isOk());
        json(TestTokens.admin(), patch("/api/v1/admin/orders/" + id + "/delivery-data"), "{\"telefono\":\"+56911111111\"}")
                .andExpect(status().isConflict());

        long retiro = pedidoConfirmado(nuevoCliente(), "RETIRO_TIENDA");
        json(TestTokens.admin(), patch("/api/v1/admin/orders/" + retiro + "/delivery-data"), "{\"direccion\":\"Calle 12345\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errores.direccion").exists());
    }

    @Test
    void listadosConBusquedaYFiltros() throws Exception {
        long uid = nuevoCliente();
        long id = pedidoConfirmado(uid, "RETIRO_TIENDA");
        String numero = String.format("PED-%06d", id);
        como(TestTokens.admin(), get("/api/v1/admin/orders?q=" + numero)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElementos").value(1))
                .andExpect(jsonPath("$.contenido[0].userId").value(uid));
        como(TestTokens.admin(), get("/api/v1/admin/orders?userId=" + uid + "&estado=CANCELADO"))
                .andExpect(jsonPath("$.totalElementos").value(0));
        como(TestTokens.cliente(uid), get("/api/v1/orders/me?q=" + numero + "&estado=CONFIRMADO"))
                .andExpect(jsonPath("$.totalElementos").value(1));
        como(TestTokens.cliente(nuevoCliente()), get("/api/v1/orders/me?q=" + numero))
                .andExpect(jsonPath("$.totalElementos").value(0));
        como(TestTokens.admin(), get("/api/v1/admin/orders?desde=2026-05-02&hasta=2026-05-01")).andExpect(status().isBadRequest());
        como(TestTokens.admin(), get("/api/v1/admin/orders?size=500")).andExpect(status().isBadRequest());
    }

    @Test
    void seguimientoDeCanceladoNoSeMuestraAvanzando() throws Exception {
        long uid = nuevoCliente();
        long id = pedidoConfirmado(uid, "RETIRO_TIENDA");
        cambiarEstado(id, "CANCELADO", "Sin stock real");
        como(TestTokens.cliente(uid), get("/api/v1/orders/me/" + id + "/tracking")).andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelado").value(true))
                .andExpect(jsonPath("$.mensaje").value("Tu pedido fue cancelado"))
                .andExpect(jsonPath("$.pasos[1].completado").value(true))
                .andExpect(jsonPath("$.pasos[1].actual").value(false))
                .andExpect(jsonPath("$.pasos[2].completado").value(false));
    }

    // ===================== Contrato interno (PostSale, Lote 4) =====================

    @Test
    void internoConsultaYCancelacionIdempotente() throws Exception {
        long uid = nuevoCliente();
        long id = pedidoConfirmado(uid, "RETIRO_TIENDA");
        mockMvc.perform(get("/api/v1/internal/orders/" + id).header("Authorization", TokensServicioPrueba.bearer(Servicios.POSTSALE))).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(uid))
                .andExpect(jsonPath("$.estado").value("CONFIRMADO"))
                .andExpect(jsonPath("$.items[0].productId").value(1))
                .andExpect(jsonPath("$.items[0].cantidad").value(2));
        String body = "{\"solicitudId\":7,\"motivo\":\"Cancelación aprobada\"}";
        mockMvc.perform(post("/api/v1/internal/orders/" + id + "/cancel").header("Authorization", TokensServicioPrueba.bearer(Servicios.POSTSALE)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.yaCancelado").value(false))
                .andExpect(jsonPath("$.estado").value("CANCELADO"));
        mockMvc.perform(post("/api/v1/internal/orders/" + id + "/cancel").header("Authorization", TokensServicioPrueba.bearer(Servicios.POSTSALE)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.yaCancelado").value(true));
        verify(catalog, times(1)).aplicarOperacion(eq("ORDERS-PEDIDO-" + id + "-CANCELACION"), anyString(), eq("ENTRADA"), anyList());
        mockMvc.perform(get("/api/v1/internal/orders/999999").header("Authorization", TokensServicioPrueba.bearer(Servicios.POSTSALE))).andExpect(status().isNotFound());
    }

    @Test
    void internoNoCancelaDespachado_409() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        cambiarEstado(id, "PREPARANDO", null);
        despachar(id, "{\"transportista\":\"Chilexpress\"}").andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/internal/orders/" + id + "/cancel").header("Authorization", TokensServicioPrueba.bearer(Servicios.POSTSALE)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"solicitudId\":8,\"motivo\":\"Tarde\"}")).andExpect(status().isConflict());
        verify(notificaciones, never()).notificar(eq("ORDERS-PEDIDO-" + id + "-CANCELADO"), anyLong(), anyString(),
                anyString(), anyString(), anyLong());
    }

    // ===================== Revisión Lote 3: errores de Catalog que NO prueban falta de stock =====================

    private long pendientePor(RespuestaOperacion respuesta) throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 2, 1);
        when(catalog.aplicarOperacion(anyString(), anyString(), eq("SALIDA"), anyList())).thenReturn(respuesta);
        String r = confirmar(uid, "4500", null, "RETIRO_TIENDA").andExpect(status().isAccepted())
                .andExpect(jsonPath("$.pedido.estado").value("PENDIENTE"))
                .andReturn().getResponse().getContentAsString();
        como(TestTokens.cliente(uid), get("/api/v1/cart")).andExpect(jsonPath("$.vacio").value(true));
        return ((Number) JsonPath.read(r, "$.pedido.id")).longValue();
    }

    @Test
    void conflictoSinFaltaDeStockConfirmadaNoCancela() throws Exception {
        long id = pendientePor(new RespuestaOperacion(ResultadoOperacion.CONFLICTO, "Stock insuficiente para el producto 2", 409));
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id)).andExpect(jsonPath("$.estado").value("PENDIENTE"))
                .andExpect(jsonPath("$.historial[1].motivo").value("Descuento de stock por confirmar"));
    }

    @Test
    void operacionIdRepetidaNoSeInterpretaComoFaltaDeStock() throws Exception {
        when(catalog.disponibilidad(anyList())).thenAnswer(inv -> disponibilidad(inv.getArgument(0)));
        stockSeAgotaDespuesDe(2);
        pendientePor(new RespuestaOperacion(ResultadoOperacion.CONFLICTO,
                "La operación ORDERS-PEDIDO-1-VENTA ya fue registrada con otros productos, cantidades o motivo", 409));
    }

    @Test
    void datosInvalidosEnCatalogNoCancelan() throws Exception {
        pendientePor(new RespuestaOperacion(ResultadoOperacion.RECHAZADA, "operacionId no válido", 400));
    }

    @Test
    void confirmarPendienteConConflictoNoCambiaElPedido() throws Exception {
        long id = pendientePor(new RespuestaOperacion(ResultadoOperacion.NO_CONFIRMADA, "caído"));
        when(catalog.aplicarOperacion(anyString(), anyString(), eq("SALIDA"), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.CONFLICTO,
                        "La operación ORDERS-PEDIDO-" + id + "-VENTA ya fue registrada con otros productos, cantidades o motivo", 409));
        cambiarEstado(id, "CONFIRMADO", null).andExpect(status().isConflict());
        cambiarEstado(id, "CANCELADO", "Revisión").andExpect(status().isConflict());
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id)).andExpect(jsonPath("$.estado").value("PENDIENTE"));
        verify(catalog, never()).aplicarOperacion(anyString(), anyString(), eq("ENTRADA"), anyList());
    }

    // ===================== Revisión Lote 3: cancelación con la reposición sin confirmar =====================

    @Test
    void reposicionNoConfirmadaQuedaPendienteYSeReintenta() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "RETIRO_TIENDA");
        when(catalog.aplicarOperacion(anyString(), anyString(), eq("ENTRADA"), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.NO_CONFIRMADA, "caído"))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.APLICADA, null, 200));
        cambiarEstado(id, "CANCELADO", "Cliente desistió").andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("CANCELADO"))
                .andExpect(jsonPath("$.reposicionStockPendiente").value(true));
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isConflict());
        cambiarEstado(id, "CANCELADO", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.reposicionStockPendiente").value(false));
        cambiarEstado(id, "CANCELADO", "Otra vez").andExpect(status().isConflict());
        verify(catalog, times(2)).aplicarOperacion(eq("ORDERS-PEDIDO-" + id + "-CANCELACION"), anyString(), eq("ENTRADA"), anyList());
    }

    @Test
    void postVentaReintentaLaReposicionPendiente() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "RETIRO_TIENDA");
        when(catalog.aplicarOperacion(anyString(), anyString(), eq("ENTRADA"), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.NO_CONFIRMADA, "caído"))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.APLICADA, null, 200));
        String body = "{\"solicitudId\":9,\"motivo\":\"Cancelación aprobada\"}";
        mockMvc.perform(post("/api/v1/internal/orders/" + id + "/cancel").header("Authorization", TokensServicioPrueba.bearer(Servicios.POSTSALE)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.yaCancelado").value(false))
                .andExpect(jsonPath("$.reposicionStockPendiente").value(true));
        mockMvc.perform(post("/api/v1/internal/orders/" + id + "/cancel").header("Authorization", TokensServicioPrueba.bearer(Servicios.POSTSALE)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.yaCancelado").value(true))
                .andExpect(jsonPath("$.reposicionStockPendiente").value(false));
        mockMvc.perform(post("/api/v1/internal/orders/" + id + "/cancel").header("Authorization", TokensServicioPrueba.bearer(Servicios.POSTSALE)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.yaCancelado").value(true));
        verify(catalog, times(2)).aplicarOperacion(eq("ORDERS-PEDIDO-" + id + "-CANCELACION"), anyString(), eq("ENTRADA"), anyList());
    }

    // ===================== Lote 5 · Integraciones de HU-78 =====================

    @Test
    void internoPedidosActivosParaAccounts() throws Exception {
        long sinPedidos = nuevoCliente();
        mockMvc.perform(get("/api/v1/internal/orders/users/" + sinPedidos + "/active-exists").header("Authorization", TokensServicioPrueba.bearer(Servicios.ACCOUNTS))).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(sinPedidos)).andExpect(jsonPath("$.existe").value(false));
        long uid = nuevoCliente();
        long id = pedidoConfirmado(uid, "DESPACHO_DOMICILIO");
        mockMvc.perform(get("/api/v1/internal/orders/users/" + uid + "/active-exists").header("Authorization", TokensServicioPrueba.bearer(Servicios.ACCOUNTS)))
                .andExpect(jsonPath("$.existe").value(true));
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isOk());
        json(TestTokens.admin(), post("/api/v1/admin/orders/" + id + "/dispatch"), "{\"transportista\":\"Chilexpress\"}")
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/internal/orders/users/" + uid + "/active-exists").header("Authorization", TokensServicioPrueba.bearer(Servicios.ACCOUNTS)))
                .andExpect(jsonPath("$.existe").value(true));
        cambiarEstado(id, "ENTREGADO", null).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/internal/orders/users/" + uid + "/active-exists").header("Authorization", TokensServicioPrueba.bearer(Servicios.ACCOUNTS)))
                .andExpect(jsonPath("$.existe").value(false));
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("ENTREGADO"));
    }

    @Test
    void compraRechazadaSiLaCuentaNoPuedeOperar() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 1).andExpect(status().isOk());
        doThrow(new AccesoDenegadoException("Tu cuenta no puede realizar nuevas operaciones")).when(cuentas)
                .exigirCuentaActiva(uid);
        confirmar(uid, "10000", null, "RETIRO_TIENDA").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(status().isForbidden());
        doNothing().when(cuentas).exigirCuentaActiva(uid);
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(jsonPath("$.totalElementos").value(0));
        como(TestTokens.cliente(uid), get("/api/v1/cart")).andExpect(jsonPath("$.unidades").value(1));
        verify(catalog, never()).aplicarOperacion(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void compraRechazadaSiAccountsNoResponde() throws Exception {
        long uid = nuevoCliente();
        agregar(uid, 1, 1).andExpect(status().isOk());
        doThrow(new ServicioNoDisponibleException("No fue posible confirmar el estado de tu cuenta")).when(cuentas)
                .exigirCuentaActiva(uid);
        confirmar(uid, "10000", null, "RETIRO_TIENDA").andExpect(status().isServiceUnavailable());
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(status().isServiceUnavailable());
        doNothing().when(cuentas).exigirCuentaActiva(uid);
        como(TestTokens.cliente(uid), get("/api/v1/orders/me")).andExpect(jsonPath("$.totalElementos").value(0));
        verify(catalog, never()).aplicarOperacion(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void compraConCuentaActivaConsultaAccountsConElUsuarioDelToken() throws Exception {
        long uid = nuevoCliente();
        pedidoConfirmado(uid, "RETIRO_TIENDA");
        verify(cuentas, atLeastOnce()).exigirCuentaActiva(uid);
    }

    @Test
    void internoConsultaDePedidoAutorizadaParaSupport() throws Exception {
        long uid = nuevoCliente();
        long id = pedidoConfirmado(uid, "RETIRO_TIENDA");
        mockMvc.perform(get("/api/v1/internal/orders/" + id).header("Authorization", TokensServicioPrueba.bearer(Servicios.SUPPORT)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(uid));
        mockMvc.perform(get("/api/v1/internal/orders/" + id).header("Authorization", TokensServicioPrueba.bearer(Servicios.CATALOG)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/internal/orders/" + id).header("Authorization", TestTokens.cliente(uid)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void cancelacionPendienteLiberaPremioReservado() throws Exception {
        long uid = nuevoCliente();

        jdbc.update(
                "INSERT INTO ruleta_usuario (user_id, ultimo_giro, premio, estado, pedido_id) " +
                "VALUES (?, CURRENT_TIMESTAMP, 'DESCUENTO_5', 'PENDIENTE', NULL)",
                uid
        );

        agregar(uid, 1, 1).andExpect(status().isOk());

        when(catalog.aplicarOperacion(anyString(), anyString(), anyString(), anyList()))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.NO_CONFIRMADA, "Sin respuesta"))
                .thenReturn(new RespuestaOperacion(ResultadoOperacion.APLICADA, null));

        String respuesta = confirmar(uid, "9500", null, "RETIRO_TIENDA")
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        long id = ((Number) JsonPath.read(respuesta, "$.pedido.id")).longValue();

        org.junit.jupiter.api.Assertions.assertEquals(
                "RESERVADO",
                jdbc.queryForObject(
                        "SELECT estado FROM ruleta_usuario WHERE user_id=?",
                        String.class, uid
                )
        );

        cambiarEstado(id, "CANCELADO", "Cliente desistio")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("CANCELADO"));

        org.junit.jupiter.api.Assertions.assertEquals(
                "PENDIENTE",
                jdbc.queryForObject(
                        "SELECT estado FROM ruleta_usuario WHERE user_id=?",
                        String.class, uid
                ),
                "El premio debe quedar disponible al cancelar un pedido pendiente"
        );
    }

    /**
     * Regresion HU-33 / RF-PED-08:
     * actualizar un despacho existente no debe crear otro registro
     * y debe persistir los nuevos datos.
     */
    @Test
    void actualizarDespachoNoCreaOtroRegistro() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");

        cambiarEstado(id, "PREPARANDO", null)
                .andExpect(status().isOk());

        // Primer despacho
        json(TestTokens.admin(),
                post("/api/v1/admin/orders/" + id + "/dispatch"),
                "{\"transportista\":\"Chilexpress\",\"numeroSeguimiento\":\"CX-001\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"))
                .andExpect(jsonPath("$.despacho.transportista").value("Chilexpress"))
                .andExpect(jsonPath("$.despacho.numeroSeguimiento").value("CX-001"));

        // Actualizacion del mismo despacho
        json(TestTokens.admin(),
                post("/api/v1/admin/orders/" + id + "/dispatch"),
                "{\"transportista\":\"Starken\",\"numeroSeguimiento\":\"ST-002\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"))
                .andExpect(jsonPath("$.despacho.transportista").value("Starken"))
                .andExpect(jsonPath("$.despacho.numeroSeguimiento").value("ST-002"));

        // Debe existir exactamente un despacho asociado al pedido.
        Integer cantidad = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ordenes o " +
                "JOIN despacho d ON d.id = o.despacho_id " +
                "WHERE o.id = ?",
                Integer.class,
                id
        );

        org.junit.jupiter.api.Assertions.assertEquals(
                1, cantidad,
                "Actualizar el despacho no debe crear otro registro"
        );

        // Los nuevos datos deben quedar persistidos.
        String transportista = jdbc.queryForObject(
                "SELECT d.transportista FROM ordenes o " +
                "JOIN despacho d ON d.id = o.despacho_id " +
                "WHERE o.id = ?",
                String.class,
                id
        );

        String seguimiento = jdbc.queryForObject(
                "SELECT d.numero_seguimiento FROM ordenes o " +
                "JOIN despacho d ON d.id = o.despacho_id " +
                "WHERE o.id = ?",
                String.class,
                id
        );

        org.junit.jupiter.api.Assertions.assertEquals("Starken", transportista);
        org.junit.jupiter.api.Assertions.assertEquals("ST-002", seguimiento);

        // Lectura final desde el endpoint administrativo.
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"))
                .andExpect(jsonPath("$.despacho.transportista").value("Starken"))
                .andExpect(jsonPath("$.despacho.numeroSeguimiento").value("ST-002"));
    }

    // ===================== Reparación del módulo de despachos (HU-33 / RF-PED-08) =====================
    // Cuentan TODAS las filas de la tabla despacho (no solo la unida al pedido): así se detectan filas sueltas.

    private static final String FECHA_1 = "2026-01-10T10:00:00";
    private static final String FECHA_2 = "2026-01-11T15:30:00";

    private static String cuerpoDespacho(String transportista, String seguimiento, String fecha) {
        StringBuilder b = new StringBuilder("{\"transportista\":\"").append(transportista).append('"');
        if (seguimiento != null) {
            b.append(",\"numeroSeguimiento\":\"").append(seguimiento).append('"');
        }
        if (fecha != null) {
            b.append(",\"fechaDespacho\":\"").append(fecha).append('"');
        }
        return b.append('}').toString();
    }

    private long filasDespacho() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM despacho", Long.class);
    }

    private Long despachoId(long pedidoId) {
        return jdbc.queryForObject("SELECT despacho_id FROM ordenes WHERE id = ?", Long.class, pedidoId);
    }

    private String datoDespacho(long pedidoId, String columna) {
        return jdbc.queryForObject("SELECT d." + columna + " FROM ordenes o JOIN despacho d ON d.id = o.despacho_id"
                + " WHERE o.id = ?", String.class, pedidoId);
    }

    private LocalDateTime fechaDespacho(long pedidoId) {
        return jdbc.queryForObject("SELECT d.fecha_despacho FROM ordenes o JOIN despacho d ON d.id = o.despacho_id"
                + " WHERE o.id = ?", LocalDateTime.class, pedidoId);
    }

    private long eventos(long pedidoId, String motivo) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM historial_pedido WHERE orden_id = ? AND motivo = ?",
                Long.class, pedidoId, motivo);
    }

    private long historialTotal(long pedidoId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM historial_pedido WHERE orden_id = ?", Long.class, pedidoId);
    }

    /** Casos A y B: un solo registro; cada actualización modifica la MISMA fila y queda en historial y avisos. */
    @Test
    void despachoSeRegistraUnaVezYLasActualizacionesUsanLaMismaFila() throws Exception {
        long uid = nuevoCliente();
        long id = pedidoConfirmado(uid, "DESPACHO_DOMICILIO");
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isOk());
        long filasAntes = filasDespacho();

        // 1 y 2. Primer registro: una sola fila nueva y el pedido pasa a DESPACHADO
        despachar(id, cuerpoDespacho("Chilexpress", "CX-001", FECHA_1)).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"))
                .andExpect(jsonPath("$.despacho.transportista").value("Chilexpress"))
                .andExpect(jsonPath("$.despacho.numeroSeguimiento").value("CX-001"));
        assertEquals(filasAntes + 1, filasDespacho());
        Long idDespacho = despachoId(id);
        assertNotNull(idDespacho);

        // 3 y 4. Cambia el transportista: mismo id; sin fecha se conserva la original
        despachar(id, cuerpoDespacho("Starken", "CX-001", null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.despacho.transportista").value("Starken"));
        assertEquals(idDespacho, despachoId(id));
        assertEquals("Starken", datoDespacho(id, "transportista"));
        assertEquals(LocalDateTime.parse(FECHA_1), fechaDespacho(id));

        // 5. Cambia el número de seguimiento
        despachar(id, cuerpoDespacho("Starken", "ST-002", null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.despacho.numeroSeguimiento").value("ST-002"));
        assertEquals(idDespacho, despachoId(id));
        assertEquals("ST-002", datoDespacho(id, "numero_seguimiento"));

        // 6. Cambia la fecha
        despachar(id, cuerpoDespacho("Starken", "ST-002", FECHA_2)).andExpect(status().isOk());
        assertEquals(idDespacho, despachoId(id));
        assertEquals(LocalDateTime.parse(FECHA_2), fechaDespacho(id));

        // 8. Varias actualizaciones más: la tabla despacho no crece
        despachar(id, cuerpoDespacho("Blue Express", "BX-1", null)).andExpect(status().isOk());
        despachar(id, cuerpoDespacho("Correos de Chile", "CC-2", null)).andExpect(status().isOk());
        despachar(id, cuerpoDespacho("Starken", "ST-003", null)).andExpect(status().isOk());
        assertEquals(filasAntes + 1, filasDespacho());
        assertEquals(idDespacho, despachoId(id));
        assertEquals(LocalDateTime.parse(FECHA_2), fechaDespacho(id));

        // 7. Consulta nueva del pedido (Administrador y Cliente): se leen los datos persistidos
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"))
                .andExpect(jsonPath("$.despacho.transportista").value("Starken"))
                .andExpect(jsonPath("$.despacho.numeroSeguimiento").value("ST-003"));
        como(TestTokens.cliente(uid), get("/api/v1/orders/me/" + id + "/tracking")).andExpect(status().isOk())
                .andExpect(jsonPath("$.despacho.transportista").value("Starken"));

        // 9. Historial: 1 registro + 6 actualizaciones reales
        assertEquals(1, eventos(id, "Despacho registrado"));
        assertEquals(6, eventos(id, "Actualización de despacho"));

        // 10. Avisos: 1 "va en camino" y 1 por cada actualización real
        verify(notificaciones, times(1)).notificar(eq("ORDERS-PEDIDO-" + id + "-DESPACHADO"), eq(uid),
                eq("PEDIDO_ACTUALIZADO"), anyString(), anyString(), eq(id));
        verify(notificaciones, times(6)).notificar(startsWith("ORDERS-PEDIDO-" + id + "-DESPACHO-"), eq(uid),
                eq("PEDIDO_ACTUALIZADO"), eq("Despacho actualizado"), anyString(), eq(id));
    }

    /** Caso B.7: reenviar los mismos datos (doble clic) responde 200 sin historial ni aviso repetido. */
    @Test
    void reenviarLosMismosDatosNoDuplicaHistorialNiNotificaciones() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isOk());
        long filasAntes = filasDespacho();
        String mismos = cuerpoDespacho("Chilexpress", "CX-001", null);
        despachar(id, mismos).andExpect(status().isOk());
        LocalDateTime fechaOriginal = fechaDespacho(id);
        long historial = historialTotal(id);

        despachar(id, mismos).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"))
                .andExpect(jsonPath("$.despacho.transportista").value("Chilexpress"));
        despachar(id, cuerpoDespacho(" Chilexpress ", " CX-001 ", null)).andExpect(status().isOk());

        assertEquals(filasAntes + 1, filasDespacho());
        assertEquals(historial, historialTotal(id));
        assertEquals(0, eventos(id, "Actualización de despacho"));
        assertEquals(fechaOriginal, fechaDespacho(id));
        verify(notificaciones, never()).notificar(startsWith("ORDERS-PEDIDO-" + id + "-DESPACHO-"), anyLong(),
                anyString(), anyString(), anyString(), anyLong());
    }

    /** Caso D: CONFIRMADO, CANCELADO y ENTREGADO no registran ni actualizan despacho, y no crean filas. */
    @Test
    void despachoEnEstadoNoPermitidoSeRechazaSinCrearRegistros() throws Exception {
        long filasAntes = filasDespacho();

        long confirmado = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        despachar(confirmado, cuerpoDespacho("Chilexpress", "CX-9", null)).andExpect(status().isConflict());
        assertNull(despachoId(confirmado));

        long cancelado = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        cambiarEstado(cancelado, "CANCELADO", "Cliente desistio").andExpect(status().isOk());
        despachar(cancelado, cuerpoDespacho("Chilexpress", "CX-9", null)).andExpect(status().isConflict());
        assertNull(despachoId(cancelado));
        assertEquals(filasAntes, filasDespacho());

        long entregado = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        cambiarEstado(entregado, "PREPARANDO", null).andExpect(status().isOk());
        despachar(entregado, cuerpoDespacho("Chilexpress", "CX-10", null)).andExpect(status().isOk());
        cambiarEstado(entregado, "ENTREGADO", null).andExpect(status().isOk());
        Long idDespacho = despachoId(entregado);
        long historial = historialTotal(entregado);
        despachar(entregado, cuerpoDespacho("Starken", "ST-10", null)).andExpect(status().isConflict());
        assertEquals(idDespacho, despachoId(entregado));
        assertEquals("Chilexpress", datoDespacho(entregado, "transportista"));
        assertEquals(historial, historialTotal(entregado));
        assertEquals(filasAntes + 1, filasDespacho());
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + entregado)).andExpect(jsonPath("$.estado").value("ENTREGADO"));
    }

    /** El cambio de estado general ya no deja pedidos DESPACHADO sin despacho; el camino correcto sigue igual. */
    @Test
    void cambioDeEstadoGeneralNoDespachaSinRegistrarElDespacho() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isOk());
        long filasAntes = filasDespacho();
        long historial = historialTotal(id);

        cambiarEstado(id, "DESPACHADO", null).andExpect(status().isConflict());
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("PREPARANDO"))
                .andExpect(jsonPath("$.despacho").doesNotExist());
        assertNull(despachoId(id));
        assertEquals(filasAntes, filasDespacho());
        assertEquals(historial, historialTotal(id));

        despachar(id, cuerpoDespacho("Chilexpress", null, null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"));
        assertEquals(filasAntes + 1, filasDespacho());
    }

    /** Caso C: pedido DESPACHADO sin despacho (dato antiguo). Se crea el único que falta y luego se actualiza. */
    @Test
    void pedidoDespachadoSinDespachoSeCompletaUnaSolaVez() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isOk());
        // Simula un pedido que quedó DESPACHADO sin despacho (como lo permitía antes el cambio de estado general)
        jdbc.update("UPDATE ordenes SET estado = 'DESPACHADO' WHERE id = ?", id);
        long filasAntes = filasDespacho();

        despachar(id, cuerpoDespacho("Chilexpress", "CX-77", null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("DESPACHADO"))
                .andExpect(jsonPath("$.despacho.transportista").value("Chilexpress"));
        Long idDespacho = despachoId(id);
        assertNotNull(idDespacho);
        assertEquals(filasAntes + 1, filasDespacho());
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM historial_pedido WHERE orden_id = ?"
                + " AND motivo = 'Despacho registrado' AND estado_anterior = 'DESPACHADO' AND estado_nuevo = 'DESPACHADO'",
                Long.class, id));

        despachar(id, cuerpoDespacho("Starken", "ST-77", null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.despacho.transportista").value("Starken"));
        assertEquals(idDespacho, despachoId(id));
        assertEquals(filasAntes + 1, filasDespacho());
        assertEquals(1, eventos(id, "Despacho registrado"));
        assertEquals(1, eventos(id, "Actualización de despacho"));
    }

    /** Caso E: dos solicitudes simultáneas sobre un pedido PREPARANDO crean UN solo despacho (bloqueo del pedido). */
    @Test
    void dosDespachosSimultaneosNoCreanDosRegistros() throws Exception {
        long id = pedidoConfirmado(nuevoCliente(), "DESPACHO_DOMICILIO");
        cambiarEstado(id, "PREPARANDO", null).andExpect(status().isOk());
        long filasAntes = filasDespacho();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            Future<Integer> a = executor.submit(solicitudDespacho(id, "Chilexpress", inicio));
            Future<Integer> b = executor.submit(solicitudDespacho(id, "Starken", inicio));
            inicio.countDown();
            assertEquals(200, a.get(30, TimeUnit.SECONDS));
            assertEquals(200, b.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
        assertEquals(filasAntes + 1, filasDespacho());
        assertNotNull(despachoId(id));
        assertEquals(1, eventos(id, "Despacho registrado"));
        assertEquals(1, eventos(id, "Actualización de despacho")); // la segunda solicitud actualiza la misma fila
        como(TestTokens.admin(), get("/api/v1/admin/orders/" + id)).andExpect(jsonPath("$.estado").value("DESPACHADO"));
    }

    private Callable<Integer> solicitudDespacho(long id, String transportista, CountDownLatch inicio) {
        return () -> {
            inicio.await();
            return despachar(id, cuerpoDespacho(transportista, null, null)).andReturn().getResponse().getStatus();
        };
    }
}
