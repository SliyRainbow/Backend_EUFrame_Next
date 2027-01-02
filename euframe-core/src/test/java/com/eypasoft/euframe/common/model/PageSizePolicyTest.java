package com.eypasoft.euframe.common.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PageSizePolicyTest {

    @Test
    void resolveAppliesDefaultAndPolicyMaximum() {
        assertThat(PageSizePolicy.PUBLIC.resolve(0)).isEqualTo(PageSizePolicy.DEFAULT_SIZE);
        assertThat(PageSizePolicy.PUBLIC.resolve(-10)).isEqualTo(PageSizePolicy.DEFAULT_SIZE);
        assertThat(PageSizePolicy.PUBLIC.resolve(1)).isEqualTo(1);
        assertThat(PageSizePolicy.PUBLIC.resolve(25)).isEqualTo(25);
        assertThat(PageSizePolicy.PUBLIC.resolve(50)).isEqualTo(50);
        assertThat(PageSizePolicy.PUBLIC.resolve(51)).isEqualTo(50);

        assertThat(PageSizePolicy.BACKOFFICE.resolve(0)).isEqualTo(PageSizePolicy.DEFAULT_SIZE);
        assertThat(PageSizePolicy.BACKOFFICE.resolve(-1)).isEqualTo(PageSizePolicy.DEFAULT_SIZE);
        assertThat(PageSizePolicy.BACKOFFICE.resolve(75)).isEqualTo(75);
        assertThat(PageSizePolicy.BACKOFFICE.resolve(100)).isEqualTo(100);
        assertThat(PageSizePolicy.BACKOFFICE.resolve(250)).isEqualTo(100);
    }

    @Test
    void fromOneBasedClampsPageAndSizeWithoutUnderflow() {
        assertThat(PageSizePolicy.PUBLIC.fromOneBased(1, 20)).isEqualTo(new PageWindow(0, 20));
        assertThat(PageSizePolicy.PUBLIC.fromOneBased(3, 15)).isEqualTo(new PageWindow(2, 15));
        assertThat(PageSizePolicy.PUBLIC.fromOneBased(0, 0)).isEqualTo(new PageWindow(0, PageSizePolicy.DEFAULT_SIZE));
        assertThat(PageSizePolicy.PUBLIC.fromOneBased(-5, 999)).isEqualTo(new PageWindow(0, 50));
        assertThat(PageSizePolicy.PUBLIC.fromOneBased(Integer.MIN_VALUE, -1))
                .isEqualTo(new PageWindow(0, PageSizePolicy.DEFAULT_SIZE));

        assertThat(PageSizePolicy.BACKOFFICE.fromOneBased(2, 200)).isEqualTo(new PageWindow(1, 100));
        assertThat(PageSizePolicy.BACKOFFICE.fromOneBased(0, -3))
                .isEqualTo(new PageWindow(0, PageSizePolicy.DEFAULT_SIZE));
    }
}
