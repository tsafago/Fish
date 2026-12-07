package fish.model;

import java.util.Objects;

/** Physical desktop pixels, independent of the JavaFX scene's logical size. */
public record WindowPlacement(String monitor,int dpi,Mode mode,Rect work,Rect frame,Rect outer,Rect normal) {
    public enum Mode { NORMAL, MAXIMIZED, FULLSCREEN, FULLSCREEN_MAXIMIZED }

    public record Rect(int left,int top,int right,int bottom) {
        public Rect {
            if (left< -1_000_000 || top< -1_000_000 || right>1_000_000 || bottom>1_000_000
                    || right<=left || bottom<=top || right-left>65536 || bottom-top>65536)
                throw new IllegalArgumentException("Invalid physical window rectangle.");
        }
        private static Rect read(String value) {
            String[] parts=value.split(",",-1);
            if (parts.length!=4) throw new IllegalArgumentException("Invalid physical window rectangle.");
            return new Rect(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),Integer.parseInt(parts[2]),Integer.parseInt(parts[3]));
        }
        private String encode() { return left+","+top+","+right+","+bottom; }
        public void copyTo(int[] target,int offset) {
            target[offset]=left; target[offset+1]=top; target[offset+2]=right; target[offset+3]=bottom;
        }
    }

    public WindowPlacement {
        if (monitor.isBlank() || monitor.length()>31 || monitor.indexOf('|')>=0 || monitor.chars().anyMatch(Character::isISOControl)
                || dpi<48 || dpi>960) throw new IllegalArgumentException("Invalid shortcut display or DPI.");
        Objects.requireNonNull(mode);
        Objects.requireNonNull(work);
        Objects.requireNonNull(outer);
        Objects.requireNonNull(normal);
    }

    public String encode() {
        return String.join("|",monitor,Integer.toString(dpi),mode.name(),work.encode(),
                frame==null ? "" : frame.encode(),outer.encode(),normal.encode());
    }

    public static WindowPlacement decode(String value) {
        String[] parts=value.split("\\|",-1);
        if (parts.length!=7) throw new IllegalArgumentException("Invalid desktop shortcut placement.");
        return new WindowPlacement(parts[0],Integer.parseInt(parts[1]),Mode.valueOf(parts[2]),Rect.read(parts[3]),
                parts[4].isEmpty() ? null : Rect.read(parts[4]),Rect.read(parts[5]),Rect.read(parts[6]));
    }
}
