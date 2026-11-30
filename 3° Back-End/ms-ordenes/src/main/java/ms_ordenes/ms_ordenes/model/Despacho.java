package ms_ordenes.ms_ordenes.model;

import jakarta.validation.constraints.*;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import ms_ordenes.ms_ordenes.exception.ValidacionNegocioException;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;

/**
 * UML 02 Despacho (Pedido "1" *-- "0..1" Despacho). Lote 3 (RF-PED-08, HU-33).
 * numeroSeguimiento es opcional: el seguimiento no exige tracking externo (RF-MIP-03, RN-40).
 */
@Entity
@Table(name = "despacho")
public class Despacho {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    // Atributo id: propiedad que se guarda o utiliza en esta entidad.
    private Long id;

    @Column(name = "fecha_despacho", nullable = false)
    @NotNull
    // Atributo fechaDespacho: propiedad que se guarda o utiliza en esta entidad.
    private LocalDateTime fechaDespacho;

    @Column(nullable = false, length = 100)
    // Atributo transportista: propiedad que se guarda o utiliza en esta entidad.
    private String transportista;

    @Column(name = "numero_seguimiento", length = 100)
    // Atributo numeroSeguimiento: propiedad que se guarda o utiliza en esta entidad.
    private String numeroSeguimiento;

    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método Despacho (despacho).
    protected Despacho() {
    }

    Despacho(String transportista, String numeroSeguimiento, LocalDateTime fechaDespacho) {
        actualizar(transportista, numeroSeguimiento, fechaDespacho);
    }

    /**
     * Valida y aplica los datos sobre ESTE mismo despacho (nunca crea otro). Devuelve true si algún dato cambió,
     * para que Orden no registre historial ni avise cuando se reenvían los mismos datos (doble clic).
     * Reparación despachos: fechaDespacho null en un despacho que ya existe CONSERVA la fecha registrada
     * (antes se reemplazaba por "ahora" en cada actualización). En un despacho nuevo, null = ahora.
     * Las fechas se guardan en microsegundos, igual que la columna datetime(6), para comparar bien.
     */
    public boolean actualizar(String transportista, String numeroSeguimiento, LocalDateTime fechaDespacho) {
        String t = transportista == null ? "" : transportista.trim();
        if (t.isEmpty()) {
            throw new ValidacionNegocioException("Indica el transportista",
                    Map.of("transportista", "El transportista es obligatorio"));
        }
        LocalDateTime fecha;
        if (fechaDespacho != null) {
            fecha = fechaDespacho.truncatedTo(ChronoUnit.MICROS);
            if (fecha.isAfter(LocalDateTime.now().plusMinutes(5))) {
                throw new ValidacionNegocioException("La fecha de despacho no puede ser futura",
                        Map.of("fechaDespacho", "No puede ser una fecha futura"));
            }
        } else {
            fecha = this.fechaDespacho != null ? this.fechaDespacho : LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        }
        String n = numeroSeguimiento == null ? null : numeroSeguimiento.trim();
        n = n == null || n.isEmpty() ? null : n;
        boolean cambio = !t.equals(this.transportista) || !Objects.equals(n, this.numeroSeguimiento)
                || !fecha.equals(this.fechaDespacho);
        this.transportista = t;
        this.numeroSeguimiento = n;
        this.fechaDespacho = fecha;
        return cambio;
    }

    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método getId (consultar id).
    public Long getId() { return id; }
    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método getFechaDespacho (consultar fecha despacho).
    public LocalDateTime getFechaDespacho() { return fechaDespacho; }
    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método getTransportista (consultar transportista).
    public String getTransportista() { return transportista; }
    // Operación auxiliar que forma parte de la responsabilidad de esta clase. Método getNumeroSeguimiento (consultar numero seguimiento).
    public String getNumeroSeguimiento() { return numeroSeguimiento; }
}
