package com.filtercollector.api;

public class NotFoundException extends RuntimeException {

    private final String code;

    private NotFoundException(String code, String message) {
        super(message);
        this.code = code;
    }

    public static NotFoundException host(String host) {
        return new NotFoundException("HOST_NOT_FOUND", "Host " + host + " is not known");
    }

    public static NotFoundException category(long categoryId) {
        return new NotFoundException("CATEGORY_NOT_FOUND", "Category " + categoryId + " does not exist");
    }

    public static NotFoundException noSuccessfulSnapshot(long categoryId) {
        return new NotFoundException("NO_SUCCESSFUL_SNAPSHOT", "Category " + categoryId + " has no successful snapshot yet");
    }

    public static NotFoundException snapshot(long categoryId, long snapshotId) {
        return new NotFoundException("SNAPSHOT_NOT_FOUND",
                "Category " + categoryId + " has no successful snapshot with id " + snapshotId);
    }

    public String code() {
        return code;
    }
}
