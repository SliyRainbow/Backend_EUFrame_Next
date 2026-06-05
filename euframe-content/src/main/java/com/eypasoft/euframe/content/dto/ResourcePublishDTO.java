package com.eypasoft.euframe.content.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Data
public class ResourcePublishDTO {
    @NotBlank(message = "标题不能为空")
    @Size(max = 200, message = "标题最长 200 字")
    private String title;

    @Size(max = 50000, message = "正文最长 50000 字")
    private String content;

    @Size(max = 500, message = "摘要最长 500 字")
    private String summary;

    @Size(max = 500, message = "封面 URL 过长")
    private String coverUrl;

    @NotBlank(message = "类型不能为空")
    @Size(max = 30, message = "类型字段过长")
    private String type;

    @Size(max = 30, message = "评级字段过长")
    private String rating;

    private Long topicId;

    /**
     * 价格 (可选，默认 0)。
     * 后端必须在 Service 里再 cap 一次，但 DTO 层先把明显非法的值挡掉：
     *   - 不允许负数（防止"用负价格倒贴用户"型套利）
     *   - 单笔上限 999999.99（业务上不会有这么贵的虚拟商品）
     */
    @DecimalMin(value = "0.00", message = "价格不能为负")
    @DecimalMax(value = "999999.99", message = "价格超出上限")
    private BigDecimal price;

    @Size(max = 30, message = "标签数量最多 30 个")
    private List<@Size(max = 30, message = "单个标签最长 30 字") String> tags;

    private Map<String, Object> extraAttrs;

    @Size(max = 100, message = "文件数量最多 100 个")
    private List<@Valid ResourceFileDTO> files;

    @Data
    public static class ResourceFileDTO {
        @Size(max = 200, message = "文件名过长")
        private String fileName;

        @Size(max = 1000, message = "文件 URL 过长")
        private String fileUrl;

        private Long fileSize;

        @Size(max = 30, message = "文件类型字段过长")
        private String fileType; // main, subtitle, etc.
    }
}
