package fish.ui;

import fish.NativeLibrary;
import fish.model.AppTheme;
import fish.model.ColorRole;
import fish.model.ColorTheme;

/** Optional native feedback while the interactive launch owner boots JavaFX. */
public final class StartupBanner {
    private StartupBanner() {}
    private static long handle;
    private static boolean attempted;

    public static synchronized void openOnce(AppTheme selected,ColorTheme custom) {
        if (attempted) return; // A recovery/retry in this JVM is not another cold launch.
        attempted=true;
        try {
            NativeLibrary.load();
            int appearance=custom!=null ? (Ui.isDarkSurface(custom.rgb(ColorRole.BACKGROUND)) ? 2 : 1)
                    : selected==AppTheme.System ? 0 : selected.dark ? 2 : 1;
            handle=open0(appearance);
        } catch (RuntimeException | LinkageError ignored) {
            // Art must never prevent an otherwise usable workspace from opening.
        }
    }

    public static synchronized void dismiss() {
        attempted=true;
        if (handle==0) return;
        close0(handle);
        handle=0;
    }

    private static native long open0(int appearance);
    private static native void close0(long handle);
}
