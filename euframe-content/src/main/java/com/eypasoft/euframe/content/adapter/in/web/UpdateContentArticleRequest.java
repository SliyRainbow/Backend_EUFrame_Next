package com.eypasoft.euframe.content.adapter.in.web;

import jakarta.validation.constraints.PositiveOrZero;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class UpdateContentArticleRequest extends CreateContentArticleRequest {
    @PositiveOrZero
    private long expectedVersion;
}
