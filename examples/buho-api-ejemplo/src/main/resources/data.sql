-- Datos de ejemplo. Los ids salen de la identidad en el orden de inserción (1, 2, 3...).

INSERT INTO categoria (nombre) VALUES ('Bebidas');   -- 1
INSERT INTO categoria (nombre) VALUES ('Snacks');    -- 2
INSERT INTO categoria (nombre) VALUES ('Limpieza');  -- 3

INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Agua mineral 500ml',    0.50, 120, TRUE,  1); -- 1
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Jugo de naranja 1L',    1.80,  40, TRUE,  1); -- 2
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Gaseosa cola 2L',       2.10,   0, FALSE, 1); -- 3
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Te helado 500ml',       1.20,  25, TRUE,  1); -- 4
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Papas fritas 150g',     1.50,  60, TRUE,  2); -- 5
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Galletas de chocolate', 1.10,  80, TRUE,  2); -- 6
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Mani salado 200g',      2.40,  15, TRUE,  2); -- 7
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Detergente 1kg',        3.90,  30, TRUE,  3); -- 8
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Jabon de manos',        1.60,   0, FALSE, 3); -- 9
INSERT INTO producto (nombre, precio, stock, activo, categoria_id) VALUES ('Cloro 1L',              1.25,  50, TRUE,  3); -- 10

INSERT INTO pedido (fecha, estado) VALUES (DATE '2026-11-03', 'ENTREGADO'); -- 1
INSERT INTO pedido (fecha, estado) VALUES (DATE '2026-11-15', 'PENDIENTE'); -- 2
INSERT INTO pedido (fecha, estado) VALUES (DATE '2026-11-28', 'PENDIENTE'); -- 3

INSERT INTO linea_pedido (pedido_id, producto_id, cantidad, precio_unitario) VALUES (1,  1, 10, 0.50);
INSERT INTO linea_pedido (pedido_id, producto_id, cantidad, precio_unitario) VALUES (1,  5,  2, 1.50);
INSERT INTO linea_pedido (pedido_id, producto_id, cantidad, precio_unitario) VALUES (2,  8,  1, 3.90);
INSERT INTO linea_pedido (pedido_id, producto_id, cantidad, precio_unitario) VALUES (3,  2,  3, 1.80);
INSERT INTO linea_pedido (pedido_id, producto_id, cantidad, precio_unitario) VALUES (3,  6,  4, 1.10);
INSERT INTO linea_pedido (pedido_id, producto_id, cantidad, precio_unitario) VALUES (3, 10,  2, 1.25);
