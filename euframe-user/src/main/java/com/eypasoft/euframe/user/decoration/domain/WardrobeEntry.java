package com.eypasoft.euframe.user.decoration.domain;

/** 衣柜里的一件：拥有记录、这件装扮本身、是不是正穿着。 */
public record WardrobeEntry(OwnedItem owned, CatalogItem item, boolean equipped) {
}
