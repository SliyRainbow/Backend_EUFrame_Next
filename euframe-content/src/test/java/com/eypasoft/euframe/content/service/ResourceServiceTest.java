package com.eypasoft.euframe.content.service;

import com.eypasoft.euframe.content.dto.CursorPageDTO;
import com.eypasoft.euframe.content.dto.ResourceListDTO;
import com.eypasoft.euframe.content.entity.Resource;
import com.eypasoft.euframe.content.repository.ResourceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResourceServiceTest {

    @Mock
    private ResourceRepository resourceRepository;

    @InjectMocks
    private ResourceService resourceService;

    @Test
    void returnsLatestFeedWithHasMoreAndUsesReturnedCursorForNextRequest() {
        LocalDateTime newest = LocalDateTime.of(2026, 5, 1, 18, 0);
        LocalDateTime older = LocalDateTime.of(2026, 5, 1, 17, 0);
        ResourceListDTO first = resource(3L, "VIDEO", newest, 30);
        ResourceListDTO second = resource(2L, "VIDEO", older, 20);
        ResourceListDTO extra = resource(1L, "VIDEO", older.minusHours(1), 10);

        when(resourceRepository.findLatestFeedWithAuthor(eq("VIDEO"), any(Pageable.class)))
                .thenReturn(List.of(first, second, extra));

        CursorPageDTO<ResourceListDTO> firstPage = resourceService.getResourceFeed("video", "latest", null, 2);

        assertThat(firstPage.getItems()).containsExactly(first, second);
        assertThat(firstPage.getHasMore()).isTrue();
        assertThat(firstPage.getNextCursor()).isNotBlank();
        assertThat(firstPage.getSize()).isEqualTo(2);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(resourceRepository).findLatestFeedWithAuthor(eq("VIDEO"), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(3);

        clearInvocations(resourceRepository);
        when(resourceRepository.findLatestFeedAfterCursorWithAuthor(eq("VIDEO"), eq(older), eq(2L), any(Pageable.class)))
                .thenReturn(List.of(extra));

        CursorPageDTO<ResourceListDTO> secondPage = resourceService.getResourceFeed("VIDEO", "latest", firstPage.getNextCursor(), 2);

        assertThat(secondPage.getItems()).containsExactly(extra);
        assertThat(secondPage.getHasMore()).isFalse();
        assertThat(secondPage.getNextCursor()).isNull();
        verify(resourceRepository).findLatestFeedAfterCursorWithAuthor(eq("VIDEO"), eq(older), eq(2L), any(Pageable.class));
    }

    @Test
    void returnsPopularFeedWithNormalizedTypeAndClampedSize() {
        when(resourceRepository.findPopularFeedWithAuthor(eq("GALLERY"), any(Pageable.class)))
                .thenReturn(List.of());

        CursorPageDTO<ResourceListDTO> page = resourceService.getResourceFeed("picture", "popular", null, 999);

        assertThat(page.getItems()).isEmpty();
        assertThat(page.getHasMore()).isFalse();
        assertThat(page.getNextCursor()).isNull();
        assertThat(page.getSize()).isEqualTo(50);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(resourceRepository).findPopularFeedWithAuthor(eq("GALLERY"), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(51);
    }

    @Test
    void ignoresCursorWhenSortDoesNotMatchCurrentRequest() {
        LocalDateTime firstCreatedAt = LocalDateTime.of(2026, 5, 1, 18, 0);
        LocalDateTime secondCreatedAt = LocalDateTime.of(2026, 5, 1, 17, 0);
        ResourceListDTO first = resource(2L, "VIDEO", firstCreatedAt, 20);
        ResourceListDTO second = resource(1L, "VIDEO", secondCreatedAt, 10);

        when(resourceRepository.findLatestFeedWithAuthor(isNull(), any(Pageable.class)))
                .thenReturn(List.of(first, second));
        CursorPageDTO<ResourceListDTO> latestPage = resourceService.getResourceFeed(null, "latest", null, 1);

        when(resourceRepository.findPopularFeedWithAuthor(isNull(), any(Pageable.class)))
                .thenReturn(List.of());
        resourceService.getResourceFeed(null, "popular", latestPage.getNextCursor(), 20);

        verify(resourceRepository).findPopularFeedWithAuthor(isNull(), any(Pageable.class));
    }

    @Test
    void ignoresMalformedCursor() {
        String malformedCursor = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("latest|not-a-date|1|10".getBytes(StandardCharsets.UTF_8));
        when(resourceRepository.findLatestFeedWithAuthor(isNull(), any(Pageable.class)))
                .thenReturn(List.of());

        CursorPageDTO<ResourceListDTO> page = resourceService.getResourceFeed(null, "latest", malformedCursor, 20);

        assertThat(page.getItems()).isEmpty();
        verify(resourceRepository).findLatestFeedWithAuthor(isNull(), any(Pageable.class));
    }

    @Test
    void returnsRandomResourcesWithNormalizedTypeAndClampedSize() {
        Resource resource = new Resource();
        resource.setType("MUSIC");
        List<Resource> resources = List.of(resource);

        when(resourceRepository.findRandomResources("MUSIC", 50)).thenReturn(resources);

        assertThat(resourceService.getRandomResources("music", 999)).isSameAs(resources);

        verify(resourceRepository).findRandomResources("MUSIC", 50);
    }

    private ResourceListDTO resource(Long id, String type, LocalDateTime createdAt, Integer viewCount) {
        ResourceListDTO dto = new ResourceListDTO();
        dto.setId(id);
        dto.setType(type);
        dto.setCreatedAt(createdAt);
        dto.setViewCount(viewCount);
        dto.setTitle("resource-" + id);
        return dto;
    }
}
