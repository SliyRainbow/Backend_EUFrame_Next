package com.eypasoft.euframe.content.application.port.out;

import java.util.Set;

/** Hidden-body markup is interpreted at the HTML adapter boundary, never by controllers. */
public interface ContentBodyPolicyPort {
    Set<String> restrictions(String html);
    String gate(String html, Set<String> granted);
    /** Alternative occurrences of the same asset; nested blocks require all their rules. */
    java.util.List<Set<String>> assetRestrictions(String html, long assetId);
}
