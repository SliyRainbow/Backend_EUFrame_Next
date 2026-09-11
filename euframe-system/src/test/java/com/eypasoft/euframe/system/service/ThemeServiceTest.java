package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.system.entity.ThemeEntity;
import com.eypasoft.euframe.system.model.vo.ThemeVo;
import com.eypasoft.euframe.system.repository.ThemeRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ThemeServiceTest {

    private ThemeRepository repository;
    private ThemeService service;

    @BeforeEach
    void setUp() {
        repository = mock(ThemeRepository.class);
        service = new ThemeService(repository, new ObjectMapper());
    }

    @Test
    void newThemeOwnershipComesFromAuthenticatedUserNotRequestBody() {
        ThemeVo request = new ThemeVo();
        request.setName("theme");
        request.setAuthor("forged");
        request.setAuthorId(999L);

        service.saveTheme(request, 42L, "Owner");

        ArgumentCaptor<ThemeEntity> captor = ArgumentCaptor.forClass(ThemeEntity.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getAuthorId()).isEqualTo(42L);
        assertThat(captor.getValue().getAuthor()).isEqualTo("Owner");
    }

    @Test
    void sameNicknameCannotModifyThemeOwnedByAnotherUserId() {
        ThemeEntity existing = theme("id-1", 7L, "SameName", false);
        when(repository.findById("id-1")).thenReturn(Optional.of(existing));

        ThemeVo request = new ThemeVo();
        request.setId("id-1");
        request.setName("changed");

        assertThatThrownBy(() -> service.saveTheme(request, 8L, "SameName"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(403));
    }

    @Test
    void matchingDisplayNameCannotClaimThemeWithoutOwnerId() {
        ThemeEntity existing = theme("legacy", null, "LegacyOwner", false);
        when(repository.findById("legacy")).thenReturn(Optional.of(existing));

        ThemeVo request = new ThemeVo();
        request.setId("legacy");
        request.setName("changed");

        assertThatThrownBy(() -> service.saveTheme(request, 42L, "LegacyOwner"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(403));
    }

    @Test
    void privateThemeIsHiddenFromNonOwner() {
        ThemeEntity existing = theme("private", 7L, "Owner", false);
        when(repository.findById("private")).thenReturn(Optional.of(existing));

        assertThat(service.getThemeForViewer("private", 8L)).isNull();
        assertThat(service.getThemeForViewer("private", 7L)).isNotNull();
    }

    private ThemeEntity theme(String id, Long authorId, String author, boolean isPublic) {
        ThemeEntity entity = new ThemeEntity();
        entity.setId(id);
        entity.setName("theme");
        entity.setAuthorId(authorId);
        entity.setAuthor(author);
        entity.setIsPublic(isPublic);
        return entity;
    }
}
