package com.filtercollector.api;

public class ConflictException extends RuntimeException {

    private final String code;

    private ConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public static ConflictException inactiveCategory(long categoryId) {
        return new ConflictException("CATEGORY_INACTIVE",
                "Category " + categoryId + " is no longer configured and cannot be scraped");
    }

    public String code() {
        return code;
    }
}
