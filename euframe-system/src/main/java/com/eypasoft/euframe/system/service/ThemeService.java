package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.system.entity.ThemeEntity;
import com.eypasoft.euframe.system.model.vo.ThemeVo;
import com.eypasoft.euframe.system.repository.ThemeRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Slf4j
@Service
public class ThemeService {

    private final ThemeRepository themeRepository;
    private final ObjectMapper objectMapper;

    public ThemeService(ThemeRepository themeRepository, ObjectMapper objectMapper) {
        this.themeRepository = themeRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void saveTheme(ThemeVo vo, Long ownerId, String ownerDisplayName) {
        if (ownerId == null) {
            throw new BusinessException(401, "请先登录");
        }

        ThemeEntity entity = null;
        if (vo.getId() != null && !vo.getId().isBlank()) {
            entity = themeRepository.findById(vo.getId()).orElse(null);
            if (entity != null && !isOwner(entity, ownerId)) {
                throw new BusinessException(403, "无权修改他人的主题");
            }
        }

        if (vo.getForkFromId() != null && !vo.getForkFromId().isBlank()) {
            ThemeEntity parent = themeRepository.findById(vo.getForkFromId()).orElse(null);
            if (parent != null && Boolean.FALSE.equals(parent.getAllowFork())) {
                throw new BusinessException(403, "原作者已禁止二次创作");
            }
        }

        if (entity == null) {
            entity = new ThemeEntity();
        }
        BeanUtils.copyProperties(vo, entity,
                "id", "author", "authorId", "tokens", "createTime");

        entity.setAuthorId(ownerId);
        entity.setAuthor(ownerDisplayName);

        try {
            entity.setTokensJson(vo.getTokens() == null ? null : objectMapper.writeValueAsString(vo.getTokens()));
        } catch (JsonProcessingException e) {
            throw new BusinessException("主题 Tokens 格式不正确");
        }

        if (entity.getStatus() == null) entity.setStatus(1);
        if (entity.getIsPublic() == null) entity.setIsPublic(false);
        if (entity.getAllowFork() == null) entity.setAllowFork(true);
        themeRepository.save(entity);
    }

    @Transactional(readOnly = true)
    public List<ThemeVo> getMyThemes(Long ownerId) {
        if (ownerId == null) return List.of();
        return themeRepository.findByAuthorIdOrderByCreatedAtDesc(ownerId).stream()
                .map(this::convertToVo)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ThemeVo> getMarketThemes(Long currentUserId) {
        return themeRepository.findByIsPublicTrueOrderByCreatedAtDesc().stream()
                .filter(theme -> !isOwner(theme, currentUserId))
                .map(this::convertToVo)
                .toList();
    }

    @Transactional(readOnly = true)
    public ThemeVo getThemeForViewer(String id, Long viewerId) {
        ThemeEntity entity = themeRepository.findById(id).orElse(null);
        if (entity == null) return null;
        if (!Boolean.TRUE.equals(entity.getIsPublic()) && !isOwner(entity, viewerId)) return null;
        return convertToVo(entity);
    }

    @Transactional
    public void deleteTheme(String id, Long ownerId) {
        ThemeEntity entity = themeRepository.findById(id)
                .orElseThrow(() -> new BusinessException(404, "主题不存在"));
        if (!isOwner(entity, ownerId)) {
            throw new BusinessException(403, "无权删除他人的主题");
        }
        themeRepository.delete(entity);
    }

    boolean isOwner(ThemeEntity entity, Long userId) {
        return entity != null && userId != null && Objects.equals(entity.getAuthorId(), userId);
    }

    private ThemeVo convertToVo(ThemeEntity entity) {
        ThemeVo vo = new ThemeVo();
        BeanUtils.copyProperties(entity, vo);
        vo.setCreateTime(entity.getCreatedAt() == null ? null : entity.getCreatedAt().toEpochMilli());
        if (entity.getTokensJson() != null && !entity.getTokensJson().isBlank()) {
            try {
                vo.setTokens(objectMapper.readValue(entity.getTokensJson(), ThemeVo.ThemeTokens.class));
            } catch (JsonProcessingException e) {
                log.warn("主题 Tokens 解析失败 id={}", entity.getId(), e);
            }
        }
        return vo;
    }
}
