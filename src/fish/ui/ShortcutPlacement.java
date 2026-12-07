package fish.ui;

import fish.model.WindowPlacement;
import fish.model.WindowPlacement.Mode;
import fish.model.WindowPlacement.Rect;
import javafx.stage.Stage;

final class ShortcutPlacement {
    private static final System.Logger LOG=System.getLogger(ShortcutPlacement.class.getName());

    static WindowPlacement capture(Stage stage,WindowPlacement beforeFullscreen) {
        long handle=PaneWindowHit.handle(stage);
        if (handle==0) return null;
        try {
            int[] geometry=new int[19];
            String monitor=capture0(handle,geometry);
            if (monitor==null) {
                LOG.log(System.Logger.Level.WARNING,"Windows could not capture shortcut placement; saving the legacy window size.");
                return null;
            }
            boolean fullscreen=stage.isFullScreen() && beforeFullscreen!=null;
            boolean maximized=(fullscreen ? beforeFullscreen.mode()==Mode.MAXIMIZED : geometry[1]!=0);
            Mode mode=fullscreen ? (maximized ? Mode.FULLSCREEN_MAXIMIZED : Mode.FULLSCREEN)
                    : maximized ? Mode.MAXIMIZED : Mode.NORMAL;
            Rect normal=fullscreen ? (maximized ? beforeFullscreen.normal() : beforeFullscreen.outer()) : rect(geometry,14);
            return new WindowPlacement(monitor,geometry[0],mode,rect(geometry,2),
                    geometry[18]==0 ? null : rect(geometry,6),rect(geometry,10),normal);
        } catch (IllegalArgumentException | LinkageError error) {
            LOG.log(System.Logger.Level.WARNING,"Could not capture native shortcut placement; saving the legacy window size.",error);
            return null;
        }
    }

    static boolean restore(Stage stage,WindowPlacement placement) {
        long handle=PaneWindowHit.handle(stage);
        if (handle==0) return false;
        int[] geometry=new int[13];
        placement.work().copyTo(geometry,0);
        boolean windowed=placement.mode()==Mode.NORMAL;
        (windowed ? placement.outer() : placement.normal()).copyTo(geometry,4);
        if (windowed && placement.frame()!=null) {
            placement.frame().copyTo(geometry,8);
            geometry[12]=1;
        }
        try {
            if (restore0(handle,placement.monitor(),placement.dpi(),geometry)) return true;
            LOG.log(System.Logger.Level.WARNING,"Windows could not restore the saved shortcut placement.");
        } catch (LinkageError error) {
            LOG.log(System.Logger.Level.WARNING,"Native shortcut placement unavailable.",error);
        }
        return false;
    }

    private static Rect rect(int[] coordinates,int offset) {
        return new Rect(coordinates[offset],coordinates[offset+1],coordinates[offset+2],coordinates[offset+3]);
    }

    private static native String capture0(long window,int[] geometry);
    private static native boolean restore0(long window,String monitor,int dpi,int[] geometry);
    private ShortcutPlacement() {}
}
