package fish.model;

import java.util.Objects;

/**
 * How Fish looks for updates. {@code folder} is empty for the usual source, GitHub releases; otherwise it is the
 * update folder a person chose, and the only place Fish then looks.
 */
public record UpdateSettings(boolean startup, Channel channel, String ignoredVersion, boolean startupPatches, String folder) {
    public static final int MAX_FOLDER=1024;
    public enum Channel {
        PREVIEW_PATCHES, STABLE;
        @Override public String toString() {
            return this==PREVIEW_PATCHES ? "All releases (including betas)" : "Stable releases";
        }
    }
    public UpdateSettings {
        Objects.requireNonNull(channel);
        Objects.requireNonNull(ignoredVersion);
        if (!ignoredVersion.isEmpty() && !ignoredVersion.matches("(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]{0,5})"))
            throw new IllegalArgumentException("Hidden update version must be empty or a numeric X.Y.Z version.");
        Objects.requireNonNull(folder);
        if (folder.length()>MAX_FOLDER || !folder.equals(folder.strip()) || folder.chars().anyMatch(c -> c<' ' || c==127))
            throw new IllegalArgumentException("Update folder must be empty or a single line of at most "+MAX_FOLDER+" characters.");
    }
    public UpdateSettings(boolean startup,Channel channel,String ignoredVersion,boolean startupPatches) {
        this(startup,channel,ignoredVersion,startupPatches,"");
    }
    public UpdateSettings(boolean startup,Channel channel,String ignoredVersion) {
        this(startup,channel,ignoredVersion,false);
    }
    public static UpdateSettings defaults() { return new UpdateSettings(true,Channel.PREVIEW_PATCHES,""); }
    public UpdateSettings ignore(String version) { return new UpdateSettings(startup,channel,version,startupPatches,folder); }
    public UpdateSettings from(String place) { return new UpdateSettings(startup,channel,ignoredVersion,startupPatches,place); }
    /** A full Windows path to a folder: on a drive (C:\Updates) or on a network (\\server\share\Updates). */
    public static boolean isFolderPath(String value) {
        return value!=null && (value.matches("[A-Za-z]:[\\\\/][^?*\"<>|]*")
                || value.matches("[\\\\/]{2}[^\\\\/?*:\"<>|]+[\\\\/][^\\\\/?*:\"<>|]+([\\\\/][^?*\"<>|]*)?"));
    }
}
