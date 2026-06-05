package com.eypasoft.euframe.content.service;

import com.eypasoft.euframe.common.dto.DanmakuDTO;
import com.eypasoft.euframe.content.entity.Danmaku;
import com.eypasoft.euframe.content.repository.DanmakuRepository;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class DanmakuQueueListener {

    @Autowired
    private DanmakuRepository danmakuRepository;

    // 监听配置类中定义的队列名
    @RabbitListener(queues = "danmaku.save.queue")
    public void receiveDanmaku(DanmakuDTO dto) {
        if (dto == null || dto.getResourceId() == null) return;

        Danmaku entity = new Danmaku();
        entity.setResourceId(dto.getResourceId());
        entity.setUserId(dto.getUserId());
        entity.setContent(dto.getText());     // DTO的text -> Entity的content
        entity.setVideoTime(dto.getTime());    // DTO的time -> Entity的videoTime
        entity.setColor(dto.getColor());
        entity.setMode(dto.getMode());

        danmakuRepository.save(entity);
    }
}