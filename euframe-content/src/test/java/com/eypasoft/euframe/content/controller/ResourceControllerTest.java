package com.eypasoft.euframe.content.controller;

import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.content.dto.CursorPageDTO;
import com.eypasoft.euframe.content.dto.ResourceListDTO;
import com.eypasoft.euframe.content.entity.Resource;
import com.eypasoft.euframe.content.service.ResourceService;
import com.eypasoft.euframe.message.service.SocketStatsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ResourceControllerTest {

    @Mock
    private ResourceService resourceService;

    @Mock
    private SocketStatsService socketStatsService;

    @Mock
    private JwtUtil jwtUtil;

    @InjectMocks
    private ResourceController resourceController;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(resourceController).build();
    }

    @Test
    void getResourcesReturnsCursorFeedFromRootEndpoint() throws Exception {
        ResourceListDTO item = new ResourceListDTO();
        item.setId(1L);
        item.setType("VIDEO");
        item.setTitle("video");
        CursorPageDTO<ResourceListDTO> page = new CursorPageDTO<>(List.of(item), "next", true, 12);

        when(resourceService.getResourceFeed("video", "popular", "cursor-token", 12)).thenReturn(page);

        mockMvc.perform(get("/api/content/resources")
                        .param("type", "video")
                        .param("sort", "popular")
                        .param("cursor", "cursor-token")
                        .param("size", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.items[0].type").value("VIDEO"))
                .andExpect(jsonPath("$.data.nextCursor").value("next"))
                .andExpect(jsonPath("$.data.hasMore").value(true))
                .andExpect(jsonPath("$.data.size").value(12));

        verify(resourceService).getResourceFeed("video", "popular", "cursor-token", 12);
    }

    @Test
    void getRandomSupportsTypeAndSizeParameters() throws Exception {
        Resource item = new Resource();
        item.setId(1L);
        item.setType("GAME");

        when(resourceService.getRandomResources("game", 12)).thenReturn(List.of(item));

        mockMvc.perform(get("/api/content/resources/random")
                        .param("type", "game")
                        .param("size", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].type").value("GAME"));

        verify(resourceService).getRandomResources("game", 12);
    }
}
