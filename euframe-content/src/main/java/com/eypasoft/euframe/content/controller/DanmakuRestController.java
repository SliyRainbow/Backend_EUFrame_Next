package com.eypasoft.euframe.content.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.dto.DanmakuDTO;
import com.eypasoft.euframe.content.entity.Danmaku;
import com.eypasoft.euframe.content.repository.DanmakuRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/content/resources")
public class DanmakuRestController {

    @Autowired
    private DanmakuRepository danmakuRepository;

    /**
     * 供 Artplayer 播放器初始化加载该视频的所有历史弹幕
     */
    @GetMapping("/{id}/danmaku")
    public Result<List<DanmakuDTO>> getDanmakuHistory(@PathVariable Long id) {
        List<Danmaku> entities = danmakuRepository.findByResourceIdOrderByVideoTimeAsc(id);

        List<DanmakuDTO> dtos = entities.stream().map(e -> {
            DanmakuDTO dto = new DanmakuDTO();
            dto.setText(e.getContent());
            dto.setTime(e.getVideoTime());
            dto.setColor(e.getColor());
            dto.setMode(e.getMode());
            dto.setUserId(e.getUserId());
            dto.setResourceId(e.getResourceId());
            return dto;
        }).collect(Collectors.toList());

        return Result.success(dtos);
    }
}