-- =====================================================================================================
-- Reparación del módulo de despachos · bd_ordenes (MariaDB/MySQL de XAMPP)
-- La corrección del código NO necesita cambios en la base de datos: la estructura actual es correcta
-- (ordenes.despacho_id -> despacho.id, relación 1 a 1). Este archivo es para REVISAR los datos.
--
-- PARTE 1: solo lectura (SELECT / SHOW). No modifica ni borra nada. Se puede ejecutar completo.
-- PARTE 2: opcional y manual. Está comentada. Solo si la Parte 1 muestra que falta el índice único.
-- No se borran despachos sueltos ni historial: son datos históricos.
-- =====================================================================================================

USE bd_ordenes;

-- ---------------------------------------------------------------------------------------------------
-- PARTE 1 · Diagnóstico (solo lectura)
-- ---------------------------------------------------------------------------------------------------

-- 1.1 ¿A qué pedido pertenece cada despacho? pedido_id NULL = fila suelta (ningún pedido la usa).
SELECT d.id AS despacho_id, d.transportista, d.numero_seguimiento, d.fecha_despacho,
       o.id AS pedido_id, o.numero_pedido, o.estado
FROM despacho d
LEFT JOIN ordenes o ON o.despacho_id = d.id
ORDER BY d.id;

-- 1.2 Eventos de despacho con su hora, para cruzarlos con fecha_despacho de la consulta 1.1.
SELECT h.orden_id, h.id, h.fecha_hora, h.estado_anterior, h.estado_nuevo, h.motivo, h.descripcion
FROM historial_pedido h
WHERE h.motivo IN ('Despacho registrado', 'Actualización de despacho')
ORDER BY h.fecha_hora, h.id;

-- 1.3 Pedidos DESPACHADO o ENTREGADO sin despacho (quedaron así por el cambio de estado general).
--     Con la corrección, los DESPACHADO se completan una sola vez usando el formulario de despacho.
SELECT id, numero_pedido, estado
FROM ordenes
WHERE estado IN ('DESPACHADO', 'ENTREGADO') AND despacho_id IS NULL
ORDER BY id;

-- 1.4 ¿Hay un despacho compartido por dos pedidos? Debe devolver 0 filas.
SELECT despacho_id, COUNT(*) AS pedidos
FROM ordenes
WHERE despacho_id IS NOT NULL
GROUP BY despacho_id
HAVING COUNT(*) > 1;

-- 1.5 ¿Existe el índice único sobre ordenes.despacho_id? Buscar una fila con Non_unique = 0.
SHOW INDEX FROM ordenes WHERE Column_name = 'despacho_id';

-- 1.6 ¿Existe la llave foránea ordenes.despacho_id -> despacho.id?
SELECT CONSTRAINT_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME
FROM information_schema.KEY_COLUMN_USAGE
WHERE TABLE_SCHEMA = 'bd_ordenes' AND TABLE_NAME = 'ordenes' AND COLUMN_NAME = 'despacho_id';

-- ---------------------------------------------------------------------------------------------------
-- PARTE 2 · OPCIONAL (manual). Ejecutar SOLO si:
--   a) la consulta 1.5 no muestra ninguna fila con Non_unique = 0, y
--   b) la consulta 1.4 devolvió 0 filas.
-- Agrega la restricción "un despacho pertenece a un solo pedido". No borra ni cambia datos.
-- Si 1.4 devolvió filas, NO ejecutar: hay que revisar esos pedidos con el equipo primero.
-- ---------------------------------------------------------------------------------------------------

-- ALTER TABLE ordenes ADD CONSTRAINT uk_ordenes_despacho_id UNIQUE (despacho_id);
