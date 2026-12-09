package com.sistemacafe.dto.common;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Representación estándar y serializable de resultados paginados.
 *
 * @param <T> Tipo de cada elemento contenido en la página.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PagedResponse<T> {

    /** Lista de elementos de la página actual. */
    private List<T> content;
    /** Índice de página base cero. */
    private int page;
    /** Tamaño máximo de elementos por página. */
    private int size;
    /** Conteo total de registros disponibles en la consulta. */
    private long totalElements;
    /** Cantidad total de páginas calculadas. */
    private int totalPages;
    /** Indica si la página actual es la primera. */
    private boolean first;
    /** Indica si la página actual es la última. */
    private boolean last;

    /**
     * Convierte un objeto {@link Page} de Spring Data a la estructura DTO {@link PagedResponse}.
     *
     * @param springPage página devuelta por el repositorio JPA.
     * @return instancia paginada lista para serialización JSON.
     */
    public static <T> PagedResponse<T> from(Page<T> springPage) {
        return PagedResponse.<T>builder()
                .content(springPage.getContent())
                .page(springPage.getNumber())
                .size(springPage.getSize())
                .totalElements(springPage.getTotalElements())
                .totalPages(springPage.getTotalPages())
                .first(springPage.isFirst())
                .last(springPage.isLast())
                .build();
    }
}
