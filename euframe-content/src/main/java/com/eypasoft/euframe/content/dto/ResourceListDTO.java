package com.eypasoft.euframe.content.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class ResourceListDTO {
    private Long id;
    private Long authorId;
    private String title;
    private String coverUrl;
    private String summary;
    private String type;
    private Integer viewCount;
    private Integer likeCount;
    private BigDecimal price;
    private LocalDateTime createdAt;

    private String authorNickname;
    private String authorAvatar;

    private Map<String, Object> extraAttrs;
    private List<String> tags;
}