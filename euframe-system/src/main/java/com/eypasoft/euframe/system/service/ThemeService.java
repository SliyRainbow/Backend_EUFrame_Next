package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.system.entity.ThemeEntity;
import com.eypasoft.euframe.system.model.vo.ThemeVo;
import com.eypasoft.euframe.system.repository.ThemeRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class ThemeService {

    @Autowired
    private ThemeRepository themeRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 保存或更新主题 (含安全校验)
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveTheme(ThemeVo vo) {
        if (vo.getForkFromId() != null && !vo.getForkFromId().isEmpty()) {
            Optional<ThemeEntity> parentOpt = themeRepository.findById(vo.getForkFromId());
            if (parentOpt.isPresent()) {
                ThemeEntity parent = parentOpt.get();
                if (Boolean.FALSE.equals(parent.getAllowFork())) {
                    if (vo.getId() != null && !vo.getId().isEmpty() && themeRepository.existsById(vo.getId())) {
                        throw new RuntimeException("安全拦截：该主题由原作者设置了【禁止二创】，无法保存修改。");
                    }
                    vo.setAllowFork(false);
                }
            }
        }

        ThemeEntity entity;
        if (vo.getId() != null && !vo.getId().isEmpty() && themeRepository.existsById(vo.getId())) {
            entity = themeRepository.findById(vo.getId()).orElse(new ThemeEntity());
        } else {
            entity = new ThemeEntity();
            entity.setId(null);
        }

        BeanUtils.copyProperties(vo, entity, "id", "tokens", "createTime", "updateTime");

        try {
            if (vo.getTokens() != null) {
                entity.setTokensJson(objectMapper.writeValueAsString(vo.getTokens()));
            }
        } catch (JsonProcessingException e) {
            e.printStackTrace();
            throw new RuntimeException("Tokens error");
        }

        if (entity.getStatus() == null) entity.setStatus(1);
        themeRepository.save(entity);
    }

    public List<ThemeVo> getMyThemes(String userId) {
        return themeRepository.findByAuthorOrderByCreateTimeDesc(userId)
                .stream().map(this::convertToVo).collect(Collectors.toList());
    }

    public List<ThemeVo> getMarketThemes(String currentUserId) {
        return themeRepository.findByIsPublicTrueAndAuthorNotOrderByCreateTimeDesc(currentUserId)
                .stream().map(this::convertToVo).collect(Collectors.toList());
    }

    public ThemeVo getThemeById(String id) {
        return themeRepository.findById(id).map(this::convertToVo).orElse(null);
    }

    public void deleteTheme(String id) {
        themeRepository.deleteById(id);
    }

    private ThemeVo convertToVo(ThemeEntity entity) {
        ThemeVo vo = new ThemeVo();
        BeanUtils.copyProperties(entity, vo);
        if (entity.getTokensJson() != null && !entity.getTokensJson().isEmpty()) {
            try {
                ThemeVo.ThemeTokens tokens = objectMapper.readValue(entity.getTokensJson(), ThemeVo.ThemeTokens.class);
                vo.setTokens(tokens);
            } catch (JsonProcessingException e) { e.printStackTrace(); }
        }
        return vo;
    }
}
