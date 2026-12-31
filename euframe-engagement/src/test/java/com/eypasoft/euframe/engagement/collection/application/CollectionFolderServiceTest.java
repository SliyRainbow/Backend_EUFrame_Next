package com.eypasoft.euframe.engagement.collection.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.engagement.collection.application.port.out.ArticleCollectionAccessPort;
import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionPersistencePort;
import com.eypasoft.euframe.engagement.collection.domain.CollectionFolder;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CollectionFolderServiceTest {
    private static final long OWNER_ID = 7L;
    private static final long OTHER_ID = 8L;
    private static final long FOLDER_ID = 101L;
    private static final long ARTICLE_ID = 505L;
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");

    @Test
    void createValidatesNameDefaultsVisibilityAndMapsDuplicateToConflict() {
        var persistence = mock(CollectionPersistencePort.class);
        var service = new CollectionFolderService(persistence, mock(ArticleCollectionAccessPort.class), owner -> { });

        assertThatThrownBy(() -> service.create(OWNER_ID, "   ", null, CollectionVisibility.PUBLIC))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus()).isEqualTo(400);

        var created = new CollectionFolder(FOLDER_ID, "Reading", "My list", CollectionVisibility.PRIVATE, false, 0, NOW, NOW);
        when(persistence.createFolder(OWNER_ID, "Reading", "My list", CollectionVisibility.PRIVATE)).thenReturn(created);
        assertThat(service.create(OWNER_ID, "  Reading  ", " My list ", null)).isEqualTo(created);

        when(persistence.createFolder(OWNER_ID, "Dup", null, CollectionVisibility.PUBLIC))
                .thenThrow(new DuplicateKeyException("uk_user_collection_name"));
        assertThatThrownBy(() -> service.create(OWNER_ID, "Dup", null, CollectionVisibility.PUBLIC))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus()).isEqualTo(409);
    }

    @Test
    void deleteRejectsDefaultFolderAndNotifiesChangesOnlyWhenNonEmpty() {
        var persistence = mock(CollectionPersistencePort.class);
        List<Long> changed = new ArrayList<>();
        var service = new CollectionFolderService(persistence, mock(ArticleCollectionAccessPort.class), changed::add);

        var defaultFolder = new CollectionFolder(1L, "默认收藏夹", null, CollectionVisibility.PRIVATE, true, 0, NOW, NOW);
        when(persistence.findOwnedFolder(OWNER_ID, 1L)).thenReturn(Optional.of(defaultFolder));
        assertThatThrownBy(() -> service.delete(OWNER_ID, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus()).isEqualTo(400);

        var customFolder = new CollectionFolder(FOLDER_ID, "Custom", null, CollectionVisibility.PUBLIC, false, 1, NOW, NOW);
        when(persistence.findOwnedFolder(OWNER_ID, FOLDER_ID)).thenReturn(Optional.of(customFolder));
        when(persistence.deleteCustomFolder(OWNER_ID, FOLDER_ID)).thenReturn(List.of(ARTICLE_ID));
        assertThat(service.delete(OWNER_ID, FOLDER_ID)).isTrue();
        assertThat(changed).containsExactly(OWNER_ID);
    }

    @Test
    void listByOwnerShowsPublicOnlyForNonOwnersAndAllForOwner() {
        var persistence = mock(CollectionPersistencePort.class);
        var service = new CollectionFolderService(persistence, mock(ArticleCollectionAccessPort.class), owner -> { });

        service.listByOwner(OWNER_ID, null);
        service.listByOwner(OWNER_ID, OTHER_ID);
        service.listByOwner(OWNER_ID, OWNER_ID);

        verify(persistence, org.mockito.Mockito.times(2)).listFolders(OWNER_ID, true);
        verify(persistence).listFolders(OWNER_ID, false);
    }

    @Test
    void addRemoveAndMembershipEnforceOwnershipAndAccess() {
        var persistence = mock(CollectionPersistencePort.class);
        var access = mock(ArticleCollectionAccessPort.class);
        List<Long> changed = new ArrayList<>();
        var service = new CollectionFolderService(persistence, access, changed::add);

        var folder = new CollectionFolder(FOLDER_ID, "Music", null, CollectionVisibility.PUBLIC, false, 0, NOW, NOW);
        when(access.canCollect(ARTICLE_ID, OWNER_ID)).thenReturn(true);
        when(persistence.findOwnedFolder(OWNER_ID, FOLDER_ID)).thenReturn(Optional.of(folder));
        when(persistence.addArticleToCollection(FOLDER_ID, ARTICLE_ID, OWNER_ID)).thenReturn(true, false);
        when(persistence.removeArticleFromCollection(FOLDER_ID, ARTICLE_ID, OWNER_ID)).thenReturn(true, false);
        when(persistence.findArticleCollectionIds(OWNER_ID, ARTICLE_ID)).thenReturn(List.of(FOLDER_ID));

        assertThat(service.addArticle(OWNER_ID, FOLDER_ID, ARTICLE_ID)).isTrue();
        assertThat(service.addArticle(OWNER_ID, FOLDER_ID, ARTICLE_ID)).isTrue();
        assertThat(service.getArticleMembership(OWNER_ID, ARTICLE_ID).collected()).isTrue();
        assertThat(service.getArticleMembership(OWNER_ID, ARTICLE_ID).collectionIds()).containsExactly(FOLDER_ID);
        assertThat(service.removeArticle(OWNER_ID, FOLDER_ID, ARTICLE_ID)).isFalse();
        assertThat(service.removeArticle(OWNER_ID, FOLDER_ID, ARTICLE_ID)).isFalse();
        assertThat(changed).containsExactly(OWNER_ID, OWNER_ID);
    }

    @Test
    void listMineReturnsImmediatelyWhenDefaultFolderAlreadyExists() {
        var persistence = mock(CollectionPersistencePort.class);
        var service = new CollectionFolderService(persistence, mock(ArticleCollectionAccessPort.class), owner -> { });

        var defaultFolder = new CollectionFolder(1L, "默认收藏夹", null, CollectionVisibility.PRIVATE, true, 0, NOW, NOW);
        var customFolder = new CollectionFolder(FOLDER_ID, "Music", null, CollectionVisibility.PUBLIC, false, 2, NOW, NOW);
        when(persistence.listFolders(OWNER_ID, false)).thenReturn(List.of(defaultFolder, customFolder));

        assertThat(service.listMine(OWNER_ID)).containsExactly(defaultFolder, customFolder);
        verify(persistence, never()).ensureDefaultCollection(OWNER_ID);
        verify(persistence, times(1)).listFolders(OWNER_ID, false);
    }

    @Test
    void listMineLazilyCreatesDefaultFolderAndRereadsWhenMissing() {
        var persistence = mock(CollectionPersistencePort.class);
        var service = new CollectionFolderService(persistence, mock(ArticleCollectionAccessPort.class), owner -> { });

        var customFolder = new CollectionFolder(FOLDER_ID, "Music", null, CollectionVisibility.PUBLIC, false, 0, NOW, NOW);
        var defaultFolder = new CollectionFolder(1L, "默认收藏夹", null, CollectionVisibility.PRIVATE, true, 0, NOW, NOW);
        when(persistence.listFolders(OWNER_ID, false))
                .thenReturn(List.of(customFolder))
                .thenReturn(List.of(defaultFolder, customFolder));

        assertThat(service.listMine(OWNER_ID)).containsExactly(defaultFolder, customFolder);
        verify(persistence, times(1)).ensureDefaultCollection(OWNER_ID);
        verify(persistence, times(2)).listFolders(OWNER_ID, false);
    }
}
