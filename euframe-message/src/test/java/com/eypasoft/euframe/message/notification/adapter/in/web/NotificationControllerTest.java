package com.eypasoft.euframe.message.notification.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.notification.application.NotificationCategory;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.query.NotificationPageView;
import com.eypasoft.euframe.message.notification.application.query.NotificationPreferenceView;
import com.eypasoft.euframe.message.notification.application.query.NotificationUnreadCountView;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationControllerTest {
    private static final long USER_ID = 42L;

    @Test
    void listDefaultsToAllWhenCategoryIsOmittedOrBlankAndAcceptsValidCategories() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);
        NotificationPageView expected = new NotificationPageView(List.of(), null, false, 5, 2, 3);
        when(service.list(USER_ID, null, 20, NotificationCategory.ALL)).thenReturn(expected);
        when(service.list(USER_ID, 99L, 10, NotificationCategory.SYSTEM)).thenReturn(expected);
        when(service.list(USER_ID, null, 20, NotificationCategory.INTERACTIONS)).thenReturn(expected);

        assertThat(controller.list(null, 20, null, user(USER_ID)).data()).isEqualTo(expected);
        assertThat(controller.list(null, 20, "  ", user(USER_ID)).data()).isEqualTo(expected);
        assertThat(controller.list(null, 20, "ALL", user(USER_ID)).data()).isEqualTo(expected);
        assertThat(controller.list(99L, 10, "system", user(USER_ID)).data()).isEqualTo(expected);
        assertThat(controller.list(null, 20, " Interactions ", user(USER_ID)).data()).isEqualTo(expected);

        verify(service).list(USER_ID, 99L, 10, NotificationCategory.SYSTEM);
        verify(service).list(USER_ID, null, 20, NotificationCategory.INTERACTIONS);
    }

    @Test
    void listRejectsInvalidCategoryWithBadRequest() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);

        assertThatThrownBy(() -> controller.list(null, 20, "unknown", user(USER_ID)))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
        verifyNoInteractions(service);
    }

    @Test
    void unreadCountReturnsTotalAndPerCategoryCounts() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);
        var expected = new NotificationUnreadCountView(7, 3, 4);
        when(service.unreadCounts(USER_ID)).thenReturn(expected);

        var response = controller.unreadCount(user(USER_ID));

        assertThat(response.data()).isEqualTo(expected);
        verify(service).unreadCounts(USER_ID);
    }

    @Test
    void markAllReadSupportsAllSystemAndInteractionsCategories() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);
        when(service.markAllRead(USER_ID, NotificationCategory.ALL)).thenReturn(5);
        when(service.markAllRead(USER_ID, NotificationCategory.SYSTEM)).thenReturn(2);
        when(service.markAllRead(USER_ID, NotificationCategory.INTERACTIONS)).thenReturn(3);

        assertThat(controller.markAllRead(null, user(USER_ID)).data()).isEqualTo(Map.of("updated", 5));
        assertThat(controller.markAllRead("", user(USER_ID)).data()).isEqualTo(Map.of("updated", 5));
        assertThat(controller.markAllRead("all", user(USER_ID)).data()).isEqualTo(Map.of("updated", 5));
        assertThat(controller.markAllRead("SYSTEM", user(USER_ID)).data()).isEqualTo(Map.of("updated", 2));
        assertThat(controller.markAllRead("interactions", user(USER_ID)).data()).isEqualTo(Map.of("updated", 3));
    }

    @Test
    void markAllReadRejectsInvalidCategoryWithBadRequest() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);

        assertThatThrownBy(() -> controller.markAllRead("invalid", user(USER_ID)))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
        verifyNoInteractions(service);
    }

    @Test
    void endpointsRequireAuthenticatedUser() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);

        assertThatThrownBy(() -> controller.list(null, 20, "system", null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> controller.unreadCount(null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> controller.markAllRead("system", null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> controller.preferences(null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> controller.updatePreferences(new UpdateNotificationPreferencesRequest(true, false, false, false), null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(401));
        verifyNoInteractions(service);
    }

    @Test
    void listAndMarkAllReadSupportInteractionSubCategories() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);
        NotificationPageView expected = new NotificationPageView(List.of(), null, false, 6, 1, 5, 2, 2, 1);
        when(service.list(USER_ID, null, 20, NotificationCategory.REPLIES)).thenReturn(expected);
        when(service.list(USER_ID, 50L, 10, NotificationCategory.MENTIONS)).thenReturn(expected);
        when(service.list(USER_ID, null, 20, NotificationCategory.LIKES)).thenReturn(expected);
        when(service.markAllRead(USER_ID, NotificationCategory.REPLIES)).thenReturn(2);
        when(service.markAllRead(USER_ID, NotificationCategory.MENTIONS)).thenReturn(2);
        when(service.markAllRead(USER_ID, NotificationCategory.LIKES)).thenReturn(1);

        assertThat(controller.list(null, 20, "replies", user(USER_ID)).data()).isEqualTo(expected);
        assertThat(controller.list(50L, 10, " MENTIONS ", user(USER_ID)).data()).isEqualTo(expected);
        assertThat(controller.list(null, 20, "LIKES", user(USER_ID)).data()).isEqualTo(expected);

        assertThat(controller.markAllRead("replies", user(USER_ID)).data()).isEqualTo(Map.of("updated", 2));
        assertThat(controller.markAllRead("mentions", user(USER_ID)).data()).isEqualTo(Map.of("updated", 2));
        assertThat(controller.markAllRead("likes", user(USER_ID)).data()).isEqualTo(Map.of("updated", 1));
    }

    @Test
    void preferencesEndpointsDelegateGetAndPutToService() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);
        var current = new NotificationPreferenceView(false, true, false, false);
        var updated = new NotificationPreferenceView(true, false, true, false);
        when(service.getPreferences(USER_ID)).thenReturn(current);
        when(service.updatePreferences(USER_ID, true, false, true, null)).thenReturn(updated);
        when(service.updatePreferences(USER_ID, null, null, null, null)).thenReturn(updated);

        assertThat(controller.preferences(user(USER_ID)).data()).isEqualTo(current);
        assertThat(controller.updatePreferences(
                new UpdateNotificationPreferencesRequest(true, false, true, null),
                user(USER_ID)).data()).isEqualTo(updated);
        assertThat(controller.updatePreferences(null, user(USER_ID)).data()).isEqualTo(updated);

        verify(service).getPreferences(USER_ID);
        verify(service).updatePreferences(USER_ID, true, false, true, null);
        verify(service).updatePreferences(USER_ID, null, null, null, null);
    }

    private static AuthenticatedUser user(Long id) {
        return new AuthenticatedUser() {
            @Override
            public Long getId() {
                return id;
            }

            @Override
            public String getUsername() {
                return "user" + id;
            }

            @Override
            public String getNickname() {
                return "User " + id;
            }
        };
    }
}
