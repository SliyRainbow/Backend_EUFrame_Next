package com.eypasoft.euframe.collection.application;

import com.eypasoft.euframe.collection.application.port.out.ArticleCollectionAccessPort;
import com.eypasoft.euframe.collection.application.port.out.CollectionPersistencePort;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 收藏是推荐的输入：真的变了才通知，重复收藏、取消没收藏过的不通知。 */
class DefaultCollectionServiceTest {
    private static final long ARTICLE_ID = 45L;
    private static final long OWNER = 7L;

    @Test
    void onlyACollectionThatChangedIsReported() {
        CollectionPersistencePort persistence = mock(CollectionPersistencePort.class);
        ArticleCollectionAccessPort access = mock(ArticleCollectionAccessPort.class);
        when(access.canCollect(ARTICLE_ID, OWNER)).thenReturn(true);
        when(persistence.addToDefaultCollection(ARTICLE_ID, OWNER)).thenReturn(true, false);
        when(persistence.removeFromDefaultCollection(ARTICLE_ID, OWNER)).thenReturn(true, false);
        List<Long> changed = new ArrayList<>();
        DefaultCollectionService service = new DefaultCollectionService(persistence, access, changed::add);

        service.add(ARTICLE_ID, OWNER);
        service.add(ARTICLE_ID, OWNER);
        service.remove(ARTICLE_ID, OWNER);
        service.remove(ARTICLE_ID, OWNER);

        assertThat(changed).containsExactly(OWNER, OWNER);
    }
}
