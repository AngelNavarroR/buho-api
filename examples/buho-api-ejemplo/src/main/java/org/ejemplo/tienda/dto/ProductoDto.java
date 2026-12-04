package org.ejemplo.tienda.dto;

import java.math.BigDecimal;

/** Vista reducida de Producto que devuelve una búsqueda con {@code "resolverDto": true}. */
public class ProductoDto {

    private Long id;
    private String nombre;
    private BigDecimal precio;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getNombre() {
        return nombre;
    }

    public void setNombre(String nombre) {
        this.nombre = nombre;
    }

    public BigDecimal getPrecio() {
        return precio;
    }

    public void setPrecio(BigDecimal precio) {
        this.precio = precio;
    }
}
