package ma.ensa.atlas;

public enum PhotoFormat {
    JPEG("jpg", "image/jpeg"),
    PNG("png", "image/png");

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    public final String extension;
    public final String mime;

    PhotoFormat(String extension, String mime) {
        this.extension = extension;
        this.mime = mime;
    }

    public static PhotoFormat detect(byte[] bytes) {
        if (bytes.length >= 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff) {
            return JPEG;
        }
        if (bytes.length < PNG_SIGNATURE.length) return null;
        for (int index = 0; index < PNG_SIGNATURE.length; index++) {
            if (bytes[index] != PNG_SIGNATURE[index]) return null;
        }
        return PNG;
    }

    static boolean isSupported(byte[] bytes) {
        return detect(bytes) != null;
    }
}
