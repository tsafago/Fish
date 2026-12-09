package fish.ui;

import fish.Main;
import fish.model.StateStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import static fish.ui.FxTestSupport.*;

/** Opening a settings file with unreadable entries: Fish starts, says so once, and can be told not to say so again. */
public final class RepairNoticeSmoke {
    private static void check(boolean passed,String detail) {
        if (!passed) throw new AssertionError(detail);
    }

    private static ButtonBase action(TransientNotice banner,String text) {
        return (ButtonBase)children(banner).stream().filter(n -> n instanceof ButtonBase b && text.equals(b.getText())).findFirst().orElse(null);
    }

    public static void main(String[] args) throws Exception {
        Ui.install();
        var closed=new CountDownLatch(1);
        Path root=Files.createTempDirectory(Path.of("build"),"repair-notice-");
        try {
            try (StateStore writer=new StateStore(root)) { writer.save(Main.demoState(1)); }
            Properties values=StateStore.readProperties(root.resolve("workspace.xml"));
            values.remove("appTheme"); values.setProperty("connectOnStartup","sometimes"); values.setProperty("left.over","x");
            try (var out=Files.newOutputStream(root.resolve("workspace.xml"))) { values.storeToXML(out,"damaged","UTF-8"); }

            StateStore store=new StateStore(root);
            StateStore.State state=WorkspaceRecovery.load(store,new WorkspaceRecovery.Decisions() {
                @Override public WorkspaceRecovery.Choice choose(String error,boolean retry) { throw new AssertionError("A readable file must not ask what to do: "+error); }
                @Override public boolean confirm() { throw new AssertionError("Nothing to confirm"); }
                @Override public void failed(String error) { throw new AssertionError(error); }
            });
            check(state!=null && state.profiles().size()==3 && store.repairs().size()==3 && store.repairBackup()!=null,
                    "Fish opens with what the file holds and knows what it changed: "+store.repairs());
            Workspace w=fx(() -> {
                var workspace=new Workspace(store,state,Path.of("scripts","credential-store.ps1"),true);
                workspace.onClosed(closed::countDown);
                layout(workspace);
                return workspace;
            });
            try {
                fx(() -> {
                    check(w.repairBanner()==null,"No notice without a repair");
                    w.settingsRepaired(store.repairs(),store.repairBackup());
                    layout(w);
                    TransientNotice banner=w.repairBanner();
                    check(banner!=null && banner.isVisible() && banner.messageText().equals("3 settings could not be read and were reset to their defaults."),
                            "The notice says how much was reset");
                    check(action(banner,"Details")!=null && action(banner,"Don't show again")!=null && banner.closeButton()!=null,
                            "It offers the details, a way to stop it, and Dismiss");
                    String details=Workspace.repairDetails(store.repairs(),store.repairBackup());
                    check(details.contains(store.repairBackup().toString()) && details.contains("window theme") && details.contains("left.over")
                            && details.contains("Settings > General"),"Details names each change, the kept original and where to turn the notice off");
                    String evidence=System.getProperty("fish.repair.evidence");
                    if (evidence!=null) {
                        Path directory=Files.createDirectories(Path.of(evidence));
                        writeSnapshot(w.stage().getScene().getRoot(),1.0,directory.resolve("terminal-settings-repaired-notice.png"));
                        Files.writeString(directory.resolve("settings-repaired-details.txt"),details);
                    }
                    banner.closeButton().fire();
                    check(!banner.isVisible() && w.repairWarnings(),"Dismiss hides it this once");
                    w.settingsRepaired(List.of("One thing"),store.repairBackup());
                    check(banner.isVisible() && banner.messageText().startsWith("One setting")
                            && children(banner).stream().filter(n -> n instanceof ButtonBase b && "Details".equals(b.getText())).count()==1,
                            "Shown again, it has one set of actions");
                    action(banner,"Don't show again").fire();
                    check(!banner.isVisible() && !w.repairWarnings(),"Don't show again turns the notice off");
                    w.settingsRepaired(store.repairs(),store.repairBackup());
                    check(!banner.isVisible(),"Once off, a repair is silent");
                    return null;
                });
                await(() -> !store.load().repairWarnings(),"The choice was not saved");
                CheckBox toggle=fx(() -> {
                    w.preferences("General");
                    w.tutorialPreferences().openTopic("General","When Fish opens");
                    var box=(CheckBox)w.tutorialPreferences().dialog().getScene().lookup("#prefs-repair-warnings");
                    check(box!=null && !box.isSelected(),"Settings shows the notice as off");
                    box.fire();
                    check(w.repairWarnings(),"and turns it back on");
                    return box;
                });
                await(() -> store.load().repairWarnings(),"Turning the notice back on was not saved");
                await(() -> !fx(() -> w.tutorialPreferences().saving()),"Settings did not settle");
                fx(() -> { w.tutorialPreferences().forceDispose(); return null; });
                check(toggle.isSelected(),"The switch follows");
            } finally {
                Platform.runLater(() -> w.close(true));
                closed.await(10,TimeUnit.SECONDS);
            }
        } finally {
            closeAllWindows();
            try { deleteTree(root); } catch (java.io.IOException ignored) {}
        }
        System.out.println("Repair notice: opens a damaged file, reports it once, and honours Don't show again and its Settings switch.");
        Ui.finishTestRun();
    }
}
