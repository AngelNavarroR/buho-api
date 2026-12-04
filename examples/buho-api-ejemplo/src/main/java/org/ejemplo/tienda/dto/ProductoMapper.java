package org.ejemplo.tienda.dto;

import org.ejemplo.tienda.modelo.Producto;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;

import java.util.List;

/**
 * Mapper que buho-api usa con {@code "resolverDto": true} en las búsquedas de Producto:
 * se encuentra por el nombre (Producto + "Mapper") y por el método toDto(List).
 */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface ProductoMapper {

    ProductoDto toDto(Producto producto);

    List<ProductoDto> toDto(List<Producto> productos);
}
