package com.visitlog.api.photo;

public record PhotoDto(long id, String fileName, int width, int height, String thumbnailUrl) {

    public static String thumbnailUrl(long photoId) {
        return "/api/v1/photos/" + photoId + "/thumbnail";
    }

    public static PhotoDto of(long id, String fileName, int width, int height) {
        return new PhotoDto(id, fileName, width, height, thumbnailUrl(id));
    }
}
