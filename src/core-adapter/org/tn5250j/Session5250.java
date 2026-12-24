package org.tn5250j;

import java.awt.Toolkit;
import java.util.Properties;
import java.util.function.Consumer;
import org.tn5250j.framework.tn5250.Screen5250;
import org.tn5250j.framework.tn5250.tnvt;

/**
 * Fish's deliberately small controller adapter for the pinned GPL TN5250J engine.
 * No upstream GUI, scripting, host command execution or global session manager is loaded.
 */
public final class Session5250 {
    private final String name;
    private final ErrorAwareScreen screen = new ErrorAwareScreen();
    private static final class ErrorAwareScreen extends Screen5250 {
        boolean hasInputError() { return isStatusErrorCode(); }
    }
    private final tnvt engine;
    private final Consumer<String> notice;
    public Session5250(String name, String codePage, java.io.OutputStream output, Consumer<String> notice) {
        this.name = name;
        this.notice = notice;
        engine = new tnvt(this, screen, true, true);
        engine.setCodePage(codePage);
        screen.setVT(engine);
        engine.attachOutput(output);
    }
    public String getSessionName() { return name; }
    public Properties getConnectionProperties() { return new Properties(); }
    public Screen5250 getScreen() { return screen; }
    public boolean recoverableInputError() { return screen.hasInputError(); }
    public tnvt getVT() { return engine; }
    public boolean accept(byte[] record) { return engine.acceptRecord(record); }
    public void fireSessionChanged(int state) {}
    public void fireScanned(String command, String remainder) {
        throw new IllegalStateException("Host command scanning is disabled.");
    }
    public void signalBell() { Toolkit.getDefaultToolkit().beep(); }
    /** System Request goes to the host at once with no option: the record an empty answer to the former prompt
     *  sent. Nothing is asked here first; what follows is whatever the host shows. */
    public String showSystemRequest() { return ""; }
}
