package com.eypasoft.euframe.content.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class CursorPageDTO<T> {
    private List<T> items;
    private String nextCursor;
    private Boolean hasMore;
    private Integer size;
}
