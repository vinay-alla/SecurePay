package com.securepay.dto;

import org.springframework.data.domain.Sort;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

public record PageDto<T>(List<T> items, int page, int size, long total, int totalPages) {

    /** Page number and size from a query string, forced into range so odd values cannot cause an error or a huge read. */
    public static PageRequest request(int page, int size, int maxSize) {
        return request(page, size, maxSize, Sort.unsorted());
    }

    public static PageRequest request(int page, int size, int maxSize, Sort sort) {
        return PageRequest.of(Math.clamp(page, 0, 100_000), Math.clamp(size, 1, maxSize), sort);
    }

    public static <E, T> PageDto<T> of(Page<E> page, Function<E, T> mapper) {
        return new PageDto<>(page.getContent().stream().map(mapper).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
