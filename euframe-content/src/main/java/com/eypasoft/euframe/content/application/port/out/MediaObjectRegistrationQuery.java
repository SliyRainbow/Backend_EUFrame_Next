package com.eypasoft.euframe.content.application.port.out;

/** Distinguish unregistered remote leftovers from assets committed before a crash. */
public interface MediaObjectRegistrationQuery {
    boolean isRegistered(String locationCode, String providerObjectId);
    boolean isUploadAbandoned(String locationCode, String providerUploadId);
}
