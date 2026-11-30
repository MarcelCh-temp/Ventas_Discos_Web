import {useEffect,useState,type FormEvent,type ReactNode} from 'react';
import { useAppDialog } from '../components/ConfirmDialog';
import {StoreLayout} from '../components/StoreLayout';import {StoreNotice} from '../components/StoreNotice';import {useAuth} from '../state/AuthContext';
import {storeApi,clp,errorMessage,type Categoria,type Inventario,type Movimiento,type PedidoResumen,type PedidoDetalle,type ProductoAdmin,type ProductoRequest,type Promocion,type SolicitudDetalle,type TicketDetalle,type TicketResumen} from '../services/storeApi';
const cat:Categoria[]=['MUSICA','SERIES_PELICULAS_ANIME','VIDEOJUEGOS','ACCESORIOS','MERCHANDISING'];
const inputClass='form-control bg-dark text-light border-secondary';
const selectClass='form-select bg-dark text-light border-secondary';
function Label({name,children}:{name:string;children:ReactNode}){return <label className="form-label text-light mb-2 me-2">{name}{children}</label>}
function Box({title,children}:{title:string;children:ReactNode}){return <section className="card bg-black border-secondary text-light p-3 mb-4"><h2 className="h5 text-info mb-3">{title}</h2>{children}</section>}
export default function RealAdminPage(){const {session}=useAuth();const [tab,setTab]=useState('productos');const [message,setMessage]=useState('');const [error,setError]=useState('');const [busy,setBusy]=useState(false);
 const token=session?.token||'';
 const perform=async<T,>(fn:()=>Promise<T>,after?:(value:T)=>void,notice='Operación confirmada por el servidor.')=>{setBusy(true);setError('');setMessage('');try{const result=await fn();after?.(result);setMessage(notice);}catch(e){setError(errorMessage(e))}finally{setBusy(false)}};
 const tabs=[['productos','Productos'],['inventario','Inventario'],['promociones','Promociones'],['pedidos','Pedidos'],['soporte','Soporte'],['postventa','Postventa'],['usuarios','Clientes']];
 return <StoreLayout title="Administración de Ñackson Store"><p className="text-info small">Panel conectado a APIs administrativas mediante Gateway. Requiere rol ADMINISTRADOR; cada operación será validada nuevamente por el servidor.</p><StoreNotice error={error} success={message}/><div className="d-flex flex-wrap gap-2 mb-4">{tabs.map(([k,n])=><button key={k} type="button" className={'btn btn-sm '+(tab===k?'btn-danger':'btn-outline-light')} onClick={()=>{setTab(k);setError('');setMessage('')}}>{n}</button>)}</div>
 {tab==='productos'&&<ProductsAdmin token={token} busy={busy} perform={perform}/>} {tab==='inventario'&&<InventoryAdmin token={token} busy={busy} perform={perform}/>} {tab==='promociones'&&<PromotionsAdmin token={token} busy={busy} perform={perform}/>} {tab==='pedidos'&&<OrdersAdmin token={token} busy={busy} perform={perform}/>} {tab==='soporte'&&<TicketsAdmin token={token} busy={busy} perform={perform}/>} {tab==='postventa'&&<PostSaleAdmin token={token} busy={busy} perform={perform}/>} {tab==='usuarios'&&<UsersAdmin token={token} busy={busy} perform={perform}/>}
 </StoreLayout>
}
type Perform=<T,>(fn:()=>Promise<T>,after?:(value:T)=>void,notice?:string)=>Promise<void>;
type P={token:string;busy:boolean;perform:Perform};
function ProductsAdmin({token,busy,perform}:P){const {confirm:askConfirmation}=useAppDialog();const [items,setItems]=useState<ProductoAdmin[]>([]);const [q,setQ]=useState('');const [editing,setEditing]=useState<number|undefined>();const [item,setItem]=useState<ProductoRequest>({nombre:'',descripcion:'',precioBase:0,categoria:'MUSICA',genero:'',formato:'',plataforma:'',imagenUrl:''});
 const refresh=async()=>setItems((await storeApi.admin.products(token,{q,size:100})).contenido);useEffect(()=>{void refresh().catch(()=>{});},[token]);
 const save=(e:FormEvent)=>{e.preventDefault();void perform(()=>storeApi.admin.saveProduct(token,{...item,imagenUrl:item.imagenUrl?.trim()||null},editing),()=>{void refresh();setEditing(undefined);setItem({nombre:'',descripcion:'',precioBase:0,categoria:'MUSICA',genero:'',formato:'',plataforma:'',imagenUrl:''})});};
 return <><Box title="Buscar productos"><form data-nackson-react-form className="d-flex gap-2" onSubmit={e=>{e.preventDefault();void perform(refresh)}}><input className={inputClass} placeholder="Nombre o ID" value={q} onChange={e=>setQ(e.target.value)}/><button className="btn btn-outline-info">Buscar</button></form><div className="table-responsive"><table className="table table-dark table-sm mt-3"><thead><tr><th>Producto</th><th>Precio</th><th>Stock</th><th>Acciones</th></tr></thead><tbody>{items.map(p=><tr key={p.id}><td>#{p.id} {p.nombre} ({p.estado})</td><td>{clp(p.precioBase)}</td><td>{p.stockActual??'—'}</td><td><button type="button" className="btn btn-outline-info btn-sm me-2" onClick={()=>{setEditing(p.id);setItem({nombre:p.nombre,descripcion:p.descripcion||'',precioBase:p.precioBase,categoria:p.categoria,genero:p.genero,formato:p.formato,plataforma:p.plataforma||'',imagenUrl:p.imagenUrl||''})}}>Editar</button><button type="button" className="btn btn-outline-danger btn-sm" disabled={busy} onClick={async()=>{if(await askConfirmation({title:'Retirar producto',message:`¿Retirar el producto #${p.id}? Dejará de estar disponible en la tienda.`,confirmText:'Retirar',tone:'danger'}))void perform(()=>storeApi.admin.retire(token,[p.id]),()=>{void refresh()})}}>Retirar</button></td></tr>)}</tbody></table></div></Box><Box title={editing?`Editar producto #${editing}`:'Crear producto'}><form data-nackson-react-form onSubmit={save}><div className="row g-2">{(['nombre','descripcion','genero','formato','plataforma','imagenUrl'] as const).map(k=><div key={k} className="col-md-6"><Label name={k}><input className={inputClass} required={['nombre','genero','formato'].includes(k)} maxLength={k==='descripcion'?2000:k==='imagenUrl'?500:150} value={item[k] ?? ''} onChange={e=>setItem({...item,[k]:e.target.value})}/></Label></div>)}<div className="col-md-6"><Label name="Precio"><input className={inputClass} type="number" step="0.01" min="0.01" required value={item.precioBase||''} onChange={e=>setItem({...item,precioBase:Number(e.target.value)})}/></Label></div><div className="col-md-6"><Label name="Categoría"><select className={selectClass} value={item.categoria} onChange={e=>setItem({...item,categoria:e.target.value as Categoria})}>{cat.map(c=><option key={c}>{c}</option>)}</select></Label></div></div><button className="btn btn-danger mt-2" disabled={busy}>{editing?'Guardar cambios':'Crear producto'}</button>{editing&&<button type="button" className="btn btn-outline-light mt-2 ms-2" onClick={()=>setEditing(undefined)}>Cancelar edición</button>}</form></Box></>}
function InventoryAdmin({token,busy,perform}:P){const {confirm:askConfirmation,alert:showAlert}=useAppDialog();const [items,setItems]=useState<Inventario[]>([]);const [movements,setMovements]=useState<Movimiento[]>([]);const [id,setId]=useState('');const [action,setAction]=useState('ENTRADA');const [amount,setAmount]=useState('');const [motivo,setMotivo]=useState('');const [bulk,setBulk]=useState('');
 const refresh=async()=>{const [a,b]=await Promise.all([storeApi.admin.inventory(token,{size:100}),storeApi.admin.movements(token,{size:25})]);setItems(a.contenido);setMovements(b.contenido)};useEffect(()=>{void refresh().catch(()=>{});},[token]);
 const submit=async(e:FormEvent)=>{e.preventDefault();const productId=Number(id),n=Number(amount);if(!Number.isSafeInteger(productId)||productId<1||!Number.isSafeInteger(n)||n<0){void showAlert({title:'Datos inválidos',message:'ID y cantidad deben ser enteros válidos'});return;}const fn: ()=>Promise<unknown> = action==='AJUSTE'?()=>storeApi.admin.adjustment(token,productId,n,motivo):action==='UMBRAL'?()=>storeApi.admin.critical(token,productId,n):()=>storeApi.admin.movement(token,productId,action as 'ENTRADA'|'SALIDA',n,motivo);if(await askConfirmation({title:'Movimiento de inventario',message:`Producto #${id}\nOperación: ${action}\nCantidad: ${amount}${motivo.trim() ? `\nMotivo: ${motivo.trim()}` : ''}`,confirmText:'Aplicar operación',tone:action==='SALIDA'?'warning':'primary'}))void perform(fn,()=>{void refresh()});};
 return <><Box title="Inventario actual"><button type="button" className="btn btn-outline-info mb-2" onClick={()=>void perform(refresh)}>Actualizar listado</button><div className="table-responsive"><table className="table table-dark table-sm"><thead><tr><th>ID</th><th>Producto</th><th>Stock</th><th>Crítico</th><th>Disponibilidad</th></tr></thead><tbody>{items.map(p=><tr key={p.productId}><td>{p.productId}</td><td>{p.nombre}</td><td>{p.stockActual}</td><td>{p.umbralCritico}</td><td>{p.disponibilidad}</td></tr>)}</tbody></table></div></Box><Box title="Movimiento, ajuste o umbral"><form data-nackson-react-form onSubmit={submit}><div className="d-flex flex-wrap gap-2"><Label name="ID producto"><input className={inputClass} type="number" min="1" required value={id} onChange={e=>setId(e.target.value)}/></Label><Label name="Operación"><select className={selectClass} value={action} onChange={e=>setAction(e.target.value)}>{['ENTRADA','SALIDA','AJUSTE','UMBRAL'].map(k=><option key={k}>{k}</option>)}</select></Label><Label name={action==='AJUSTE'?'Nuevo stock':action==='UMBRAL'?'Nuevo umbral':'Cantidad'}><input className={inputClass} type="number" min={action==='ENTRADA'||action==='SALIDA'?1:0} step="1" required value={amount} onChange={e=>setAmount(e.target.value)}/></Label><Label name="Motivo"><input className={inputClass} required={action==='AJUSTE'} maxLength={255} value={motivo} onChange={e=>setMotivo(e.target.value)}/></Label></div><button className="btn btn-danger" disabled={busy}>Aplicar operación</button></form></Box><Box title="Actualización masiva"><p className="small text-white-50">JSON de operaciones del contrato (1–500 filas). Si una falla, el backend no aplica ninguna.</p><textarea rows={3} className={inputClass} placeholder={'[{"productId":1,"tipo":"ENTRADA","cantidad":4}]'} value={bulk} onChange={e=>setBulk(e.target.value)}/><button type="button" disabled={busy} className="btn btn-outline-warning mt-2" onClick={async()=>{try{const parsed:unknown=JSON.parse(bulk);if(!Array.isArray(parsed)||!parsed.length||parsed.length>500)throw new Error('Lista entre 1 y 500 operaciones');if(await askConfirmation({title:'Confirmar lote de inventario',message:`Se enviarán ${parsed.length} operaciones de inventario al servidor.`,confirmText:'Enviar lote',tone:'warning'}))void perform(()=>storeApi.admin.bulk(token,parsed),()=>{void refresh()});}catch(e){void showAlert({title:'Error en el lote',message:errorMessage(e)})}}}>Enviar lote</button></Box><Box title="Historial de movimientos">{movements.map(m=><p key={m.id} className="small">#{m.id} · producto {m.productId} · {m.tipo} · {m.cantidad} · {m.stockAnterior} → {m.stockResultante} · {m.fechaHora}</p>)}</Box></>}
function PromotionsAdmin({token,busy,perform}:P){const {confirm:askConfirmation,alert:showAlert}=useAppDialog();
 const [items,setItems]=useState<Promocion[]>([]);
 const [edit,setEdit]=useState<number|undefined>();
 const [name,setName]=useState('');
 const [kind,setKind]=useState<'PORCENTAJE'|'MONTO'>('PORCENTAJE');
 const [value,setValue]=useState('');
 const [start,setStart]=useState('');
 const [end,setEnd]=useState('');
 const [min,setMin]=useState('');
 const [category,setCategory]=useState('');
 const [ids,setIds]=useState('');
 const refresh=async()=>setItems((await storeApi.admin.promotions(token,{size:100})).contenido);
 useEffect(()=>{void refresh().catch(()=>{});},[token]);
 const save=(e:FormEvent)=>{
  e.preventDefault();
  const productIds=ids.split(',').map(s=>Number(s.trim())).filter(n=>Number.isSafeInteger(n)&&n>0);
  if(!category&&!productIds.length){void showAlert({title:'Datos incompletos',message:'Elige categoría o IDs de producto'});return;}
  void perform(
   ()=>storeApi.admin.savePromotion(token,{
    nombre:name,tipoDescuento:kind,valor:Number(value),fechaInicio:start,fechaFin:end,
    montoMinimoCompra:min?Number(min):null,productIds,categoria:category||null
   },edit),
   ()=>{void refresh();setEdit(undefined)}
  );
 };
 return <>
  <Box title="Promociones">
   <button type="button" className="btn btn-outline-info mb-3" onClick={()=>void perform(refresh)}>Actualizar</button>
   {items.map(p=><div key={p.id} className="border-bottom border-secondary py-2 d-flex justify-content-between flex-wrap gap-2">
    <span>#{p.id} {p.nombre}: {p.tipoDescuento} {p.valor} ({p.estado})</span>
    <span>
     <button type="button" className="btn btn-outline-info btn-sm me-2" onClick={()=>{
      setEdit(p.id);setName(p.nombre);setKind(p.tipoDescuento);setValue(String(p.valor));
      setStart(p.fechaInicio);setEnd(p.fechaFin);
      setMin(p.montoMinimoCompra!=null?String(p.montoMinimoCompra):'');
      setCategory(p.categoria||'');setIds((p.productIds||[]).join(','));
     }}>Editar</button>
     <button type="button" disabled={busy} className="btn btn-outline-danger btn-sm"
      onClick={async()=>{if(await askConfirmation({title:'Desactivar promoción',message:`¿Desactivar la promoción #${p.id}?`,confirmText:'Desactivar',tone:'danger'}))void perform(()=>storeApi.admin.deactivatePromotion(token,p.id),()=>{void refresh()})}}>
      Desactivar
     </button>
    </span>
   </div>)}
  </Box>
  <Box title={edit?`Editar promoción #${edit}`:'Crear promoción'}>
   <form data-nackson-react-form onSubmit={save}>
    <div className="row g-3">
     <div className="col-12">
      <label htmlFor="promo-nombre" className="form-label d-block mb-1">Nombre de la promoción *</label>
      <input id="promo-nombre" className={inputClass+' w-100'} required maxLength={120}
       placeholder="Ej.: Descuento Cowboy Bebop 10%" value={name} onChange={e=>setName(e.target.value)}/>
     </div>
     <div className="col-12 col-md-6">
      <label htmlFor="promo-tipo" className="form-label d-block mb-1">Tipo de descuento *</label>
      <select id="promo-tipo" className={selectClass+' w-100'} value={kind}
       onChange={e=>setKind(e.target.value as typeof kind)}>
       <option value="PORCENTAJE">Porcentaje (%)</option>
       <option value="MONTO">Monto fijo ($)</option>
      </select>
     </div>
     <div className="col-12 col-md-6">
      <label htmlFor="promo-valor" className="form-label d-block mb-1">
       {kind==='PORCENTAJE'?'Porcentaje de descuento (%) *':'Monto del descuento ($ CLP) *'}
      </label>
      <input id="promo-valor" className={inputClass+' w-100'} required type="number"
       min="0.01" step="0.01" placeholder={kind==='PORCENTAJE'?'Ej.: 10':'Ej.: 5000'}
       value={value} onChange={e=>setValue(e.target.value)}/>
     </div>
     <div className="col-12 col-md-6">
      <label htmlFor="promo-inicio" className="form-label d-block mb-1">Fecha de inicio *</label>
      <input id="promo-inicio" className={inputClass+' w-100'} required type="date"
       value={start} onChange={e=>setStart(e.target.value)}/>
     </div>
     <div className="col-12 col-md-6">
      <label htmlFor="promo-fin" className="form-label d-block mb-1">Fecha de término *</label>
      <input id="promo-fin" className={inputClass+' w-100'} required type="date"
       value={end} onChange={e=>setEnd(e.target.value)}/>
     </div>
     <div className="col-12">
      <label htmlFor="promo-minimo" className="form-label d-block mb-1">Compra mínima (opcional, $ CLP)</label>
      <input id="promo-minimo" className={inputClass+' w-100'} type="number"
       min="0.01" placeholder="Sin mínimo de compra" value={min} onChange={e=>setMin(e.target.value)}/>
     </div>
     <div className="col-12 col-md-6">
      <label htmlFor="promo-categoria" className="form-label d-block mb-1">Categoría (opcional)</label>
      <select id="promo-categoria" className={selectClass+' w-100'}
       value={category} onChange={e=>setCategory(e.target.value)}>
       <option value="">Seleccionar categoría</option>
       {cat.map(c=><option key={c} value={c}>{c.replaceAll('_',' ')}</option>)}
      </select>
     </div>
     <div className="col-12 col-md-6">
      <label htmlFor="promo-productos" className="form-label d-block mb-1">IDs de productos (opcional)</label>
      <input id="promo-productos" className={inputClass+' w-100'}
       value={ids} onChange={e=>setIds(e.target.value)} placeholder="Ej.: 1, 2, 3"/>
     </div>
    </div>
    <p className="small text-white-50 mt-2 mb-0">Debes indicar una categoría, IDs de productos o ambos.</p>
    <button type="submit" className="btn btn-danger mt-3" disabled={busy}>Guardar promoción</button>
   </form>
  </Box>
 </>;
}

function OrdersAdmin({token,busy,perform}:P){const {confirm:askConfirmation}=useAppDialog();const [items,setItems]=useState<PedidoResumen[]>([]);const [detail,setDetail]=useState<PedidoDetalle|null>(null);const [search,setSearch]=useState('');const [state,setState]=useState('PREPARANDO');const [motivo,setMotivo]=useState('');const [carrier,setCarrier]=useState('');const [tracking,setTracking]=useState('');const [nombre,setNombre]=useState('');const [phone,setPhone]=useState('');const [address,setAddress]=useState('');const [comuna,setComuna]=useState('');const refresh=async()=>setItems((await storeApi.admin.orders(token,{q:search,size:100})).contenido);useEffect(()=>{void refresh().catch(()=>{});},[token]);
// Reparación despachos: el formulario muestra el despacho del pedido abierto, no lo escrito en el pedido anterior.
const abrirPedido=(d:PedidoDetalle)=>{setDetail(d);setCarrier(d.despacho?.transportista??'');setTracking(d.despacho?.numeroSeguimiento??'');};
const transiciones:Record<string,string[]>={
  PENDIENTE:['CONFIRMADO','CANCELADO'],
  CONFIRMADO:['PREPARANDO','CANCELADO'],
  PREPARANDO:['CANCELADO'],
  DESPACHADO:['ENTREGADO'],
  ENTREGADO:[],
  CANCELADO:[]
};

const estadosPermitidos=detail
  ? transiciones[detail.estado] ?? []
  : [];

const estadoElegido=estadosPermitidos.includes(state)
  ? state
  : estadosPermitidos[0] ?? '';
return <><Box title="Pedidos y búsqueda"><form data-nackson-react-form onSubmit={e=>{e.preventDefault();void perform(refresh)}} className="d-flex gap-2"><input className={inputClass} placeholder="Número, ID o receptor" value={search} onChange={e=>setSearch(e.target.value)}/><button className="btn btn-outline-info">Buscar</button></form>{items.map(p=><div key={p.id} className="border-bottom border-secondary py-2 d-flex justify-content-between"><span>#{p.id} {p.numeroPedido} · {p.estado} · {clp(p.total)}</span><button className="btn btn-outline-light btn-sm" onClick={()=>void perform(()=>storeApi.admin.order(token,p.id),abrirPedido,'Detalle actualizado')}>Gestionar</button></div>)}</Box>{detail&&<><Box title={`Pedido #${detail.id} — ${detail.estado}`}><p>{(detail.datosEntrega?.nombreReceptor ?? "Sin receptor registrado")} · {clp(detail.total)}</p><p>Número: {detail.numeroPedido} · Cliente #{detail.userId} · Fecha: {detail.fechaCompra}</p><p>Pago simulado: {detail.metodoPago ?? 'No registrado'}</p><div className="table-responsive"><table className="table table-dark"><thead><tr><th>Producto</th><th>Precio unitario</th><th>Cantidad</th><th>Subtotal</th></tr></thead><tbody>{detail.items.map((i,index)=><tr key={index}><td>{i.nombreProducto}</td><td>{clp(i.precioUnitario)}</td><td>{i.cantidad}</td><td>{clp(i.subtotal)}</td></tr>)}</tbody></table></div><p>Subtotal: {clp(detail.subtotal)} · Descuentos: {clp(detail.descuento)} · Ruleta: {clp(detail.descuentoRuleta)} · Envío: {clp(detail.costoEnvio)} · Total: {clp(detail.total)}</p><p>Beneficio: {detail.premioRuleta || 'Ninguno'}</p>{detail.datosEntrega&&<p>Entrega: {detail.datosEntrega.metodoEntrega} · {detail.datosEntrega.telefono} · {detail.datosEntrega.direccion} {detail.datosEntrega.comuna} {detail.datosEntrega.referencia}</p>}{detail.despacho&&<p>Despacho: {detail.despacho.transportista} · {detail.despacho.numeroSeguimiento || 'Sin número externo'} · {detail.despacho.fechaDespacho}</p>}<details><summary>Historial del pedido</summary>{detail.historial.map((h,index)=><p key={index}>{h.fechaHora} — {h.estadoNuevo}: {h.descripcion}</p>)}</details><div className="d-flex flex-wrap gap-2"><Label name="Nuevo estado"><select className={selectClass} value={estadoElegido} onChange={e=>setState(e.target.value)} disabled={estadosPermitidos.length===0}>{estadosPermitidos.length===0?<option value="">Sin transiciones disponibles</option>:estadosPermitidos.map(s=><option key={s} value={s}>{s}</option>)}</select></Label><Label name="Motivo"><input className={inputClass} required={state==='CANCELADO'} value={motivo} onChange={e=>setMotivo(e.target.value)}/></Label></div><button className="btn btn-outline-warning" disabled={busy || !estadoElegido} onClick={async()=>{if(await askConfirmation({title:'Actualizar pedido',message:`Pedido #${detail.id}\nNuevo estado: ${state}`,confirmText:'Guardar estado',tone:'warning'}))void perform(()=>storeApi.admin.orderStatus(token,detail.id,estadoElegido,motivo),setDetail)}}>Guardar estado</button><hr/><h3 className="h6">Registrar despacho</h3><div className="d-flex gap-2 flex-wrap"><Label name="Transportista"><input className={inputClass} value={carrier} onChange={e=>setCarrier(e.target.value)}/></Label><Label name="Seguimiento opcional"><input className={inputClass} value={tracking} onChange={e=>setTracking(e.target.value)}/></Label></div><button className="btn btn-outline-info" disabled={busy||!carrier.trim()} onClick={()=>void perform(()=>storeApi.admin.dispatch(token,detail.id,{transportista:carrier,numeroSeguimiento:tracking}),abrirPedido)}>Registrar / actualizar despacho</button><hr/><h3 className="h6">Corrección de datos de entrega</h3><p className="small text-white-50">Completa solo los campos que quieras modificar.</p><div className="d-flex flex-wrap gap-2"><Label name="Receptor"><input className={inputClass} value={nombre} onChange={e=>setNombre(e.target.value)}/></Label><Label name="Teléfono"><input className={inputClass} value={phone} onChange={e=>setPhone(e.target.value)}/></Label><Label name="Dirección"><input className={inputClass} value={address} onChange={e=>setAddress(e.target.value)}/></Label><Label name="Comuna"><input className={inputClass} value={comuna} onChange={e=>setComuna(e.target.value)}/></Label></div><button className="btn btn-outline-light" disabled={busy||![nombre,phone,address,comuna].some(Boolean)} onClick={()=>{const body=Object.fromEntries(Object.entries({nombreReceptor:nombre,telefono:phone,direccion:address,comuna}).filter(([,v])=>v));void perform(()=>storeApi.admin.delivery(token,detail.id,body),setDetail)}}>Guardar datos</button></Box><Box title="Historial del pedido">{detail.historial.map((h,i)=><p key={i} className="small">{h.fechaHora} · {h.estadoNuevo} · {h.descripcion}</p>)}</Box></>}</>}
function TicketsAdmin({token,busy,perform}:P){const {confirm:askConfirmation}=useAppDialog();const [items,setItems]=useState<TicketResumen[]>([]);const [detail,setDetail]=useState<TicketDetalle|null>(null);const [search,setSearch]=useState('');const [reply,setReply]=useState('');const refresh=async()=>setItems((await storeApi.admin.tickets(token,{q:search,pagina:0,tamano:100})).contenido);useEffect(()=>{void refresh().catch(()=>{});},[token]);return <><Box title="Tickets"><form data-nackson-react-form onSubmit={e=>{e.preventDefault();void perform(refresh)}} className="d-flex gap-2 mb-2"><input className={inputClass} value={search} placeholder="Buscar ticket" onChange={e=>setSearch(e.target.value)}/><button className="btn btn-outline-info">Buscar</button></form>{items.map(t=><div key={t.id} className="border-bottom border-secondary py-2 d-flex justify-content-between"><span>{t.numeroTicket||t.id} · {t.asunto} · {t.estado}</span><button className="btn btn-outline-light btn-sm" onClick={()=>void perform(()=>storeApi.admin.ticket(token,t.id),setDetail,'Ticket consultado')}>Abrir</button></div>)}</Box>{detail&&<Box title={`${detail.numeroTicket||detail.id} — ${detail.estado}`}><h3 className="h6">{detail.asunto}</h3>{detail.mensajes.map(m=><p className="border-bottom border-secondary p-2" key={m.id}><strong>{m.autor}:</strong> {m.contenido}</p>)}<form data-nackson-react-form onSubmit={e=>{e.preventDefault();void perform(()=>storeApi.admin.ticketReply(token,detail.id,reply.trim()),setDetail);setReply('')}}><label className="form-label">Respuesta<textarea className={inputClass} required maxLength={2000} value={reply} onChange={e=>setReply(e.target.value)}/></label><button className="btn btn-primary d-block" disabled={busy||detail.estado==='CERRADA'}>Responder</button></form><button type="button" className="btn btn-outline-warning mt-2 me-2" disabled={busy||detail.estado!=='ABIERTA'} onClick={()=>void perform(()=>storeApi.admin.ticketProgress(token,detail.id),setDetail)}>En proceso</button><button type="button" className="btn btn-outline-danger mt-2" disabled={busy||detail.estado==='CERRADA'} onClick={async()=>{if(await askConfirmation({title:'Cerrar ticket',message:`¿Cerrar el ticket #${detail.id}?`,confirmText:'Cerrar ticket',tone:'danger'}))void perform(()=>storeApi.admin.ticketClose(token,detail.id),setDetail)}}>Cerrar ticket</button></Box>}</>}
function PostSaleAdmin({token,busy,perform}:P){const {confirm:askConfirmation}=useAppDialog();const [items,setItems]=useState<SolicitudDetalle[]>([]);const [selected,setSelected]=useState<SolicitudDetalle|null>(null);const [approve,setApprove]=useState(true);const [motivo,setMotivo]=useState('');const [itemId,setItemId]=useState('');const [quantity,setQuantity]=useState('');const [condition,setCondition]=useState<'BUENA'|'DANADA'>('BUENA');const refresh=async()=>setItems((await storeApi.admin.postSale(token,{size:100})).contenido);useEffect(()=>{void refresh().catch(()=>{});},[token]);return <><Box title="Solicitudes de postventa"><button className="btn btn-outline-info" onClick={()=>void perform(refresh)}>Actualizar</button>{items.map(p=><div key={p.id} className="py-2 border-bottom border-secondary d-flex justify-content-between"><span>#{p.id} {p.tipo}, pedido {p.pedidoId} — {p.estado}</span><button type="button" className="btn btn-outline-light btn-sm" onClick={()=>setSelected(p)}>Gestionar</button></div>)}</Box>{selected&&<Box title={`Solicitud #${selected.id} — ${selected.tipo}`}><p>Estado: {selected.estado} · {selected.motivoSolicitud}</p>{selected.items?.map(i=><p className="small" key={i.id}>Item devolución #{i.id}; producto #{i.productoId}, solicitadas {i.cantidadSolicitada}, recibidas {i.cantidadRecibida}</p>)}{selected.estado==='PENDIENTE'&&selected.tipo!=='REEMBOLSO'&&<><label className="form-label">Decisión<select className={selectClass} value={approve?'SI':'NO'} onChange={e=>setApprove(e.target.value==='SI')}><option value="SI">Aprobar</option><option value="NO">Rechazar</option></select></label><label className="form-label d-block">Motivo obligatorio<input className={inputClass} maxLength={255} value={motivo} onChange={e=>setMotivo(e.target.value)}/></label><button disabled={busy||!motivo.trim()} className="btn btn-outline-warning" onClick={async()=>{if(await askConfirmation({title:'Resolver solicitud',message:`Solicitud #${selected.id}\nDecisión: ${approve?'APROBAR':'RECHAZAR'}\nMotivo: ${motivo}`,confirmText:approve?'Aprobar':'Rechazar',tone:approve?'primary':'warning'}))void perform(()=>selected.tipo==='CANCELACION'?storeApi.admin.resolveCancel(token,selected.id,approve,motivo).then(x=>x.solicitud):storeApi.admin.resolveReturn(token,selected.id,approve,motivo),r=>{setSelected(r);void refresh()})}}>Resolver solicitud</button></>}{selected.tipo==='DEVOLUCION'&&selected.estado==='APROBADA'&&<><h3 className="h6 mt-3">Recepción física</h3><div className="d-flex gap-2 flex-wrap"><Label name="ID ítem de devolución"><input className={inputClass} type="number" min="1" value={itemId} onChange={e=>setItemId(e.target.value)}/></Label><Label name="Cantidad recibida"><input className={inputClass} type="number" min="1" step="1" value={quantity} onChange={e=>setQuantity(e.target.value)}/></Label><Label name="Condición"><select className={selectClass} value={condition} onChange={e=>setCondition(e.target.value as typeof condition)}><option>BUENA</option><option>DANADA</option></select></Label></div><button className="btn btn-outline-success" disabled={busy||!Number.isSafeInteger(Number(itemId))||Number(itemId)<1||!Number.isSafeInteger(Number(quantity))||Number(quantity)<1} onClick={async()=>{if(await askConfirmation({title:'Registrar recepción física',message:`Solicitud #${selected.id}\nÍtem: ${itemId}\nCantidad: ${quantity}\nCondición: ${condition}`,confirmText:'Registrar recepción'}))void perform(()=>storeApi.admin.reception(token,selected.id,{observaciones:'',items:[{itemDevolucionId:Number(itemId),cantidadRecibida:Number(quantity),condicion:condition}]}),r=>{setSelected(r);void refresh()})}}>Registrar recepción</button></>}</Box>}</>}
function UsersAdmin({token,busy,perform}:P){const [total,setTotal]=useState<{totalUsuarios:number;totalClientes:number}|null>(null);const [ids,setIds]=useState('');const [users,setUsers]=useState<unknown>(null);useEffect(()=>{void storeApi.admin.stats(token).then(setTotal).catch(()=>{})},[token]);return <Box title="Cuentas"><button className="btn btn-outline-info mb-3" onClick={()=>void perform(()=>storeApi.admin.stats(token),setTotal)}>Actualizar estadísticas</button>{total&&<><p>Total usuarios: <strong>{total.totalUsuarios}</strong></p><p>Total clientes: <strong>{total.totalClientes}</strong></p></>}<form data-nackson-react-form onSubmit={e=>{e.preventDefault();const list=ids.split(',').map(s=>Number(s.trim())).filter(n=>Number.isSafeInteger(n)&&n>0);if(!list.length)return;void perform(()=>storeApi.admin.users(token,list),setUsers,'Consulta de clientes completada')}}><label className="form-label d-block">IDs de clientes (separados por coma)<input className={inputClass} value={ids} onChange={e=>setIds(e.target.value)} placeholder="1,2,3"/></label><button className="btn btn-outline-warning" disabled={busy}>Consultar clientes</button></form>{users!==null&&<pre className="text-light bg-dark border border-secondary rounded p-3 mt-3" style={{whiteSpace:'pre-wrap'}}>{JSON.stringify(users,null,2)}</pre>}</Box>}
