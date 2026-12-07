package fish.ui;

import fish.Main;
import fish.model.AppTheme;
import fish.model.Layout;
import fish.model.Profile;
import fish.model.StateStore;
import fish.security.KioskMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.scene.control.Button;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ToggleButton;
import static fish.ui.FxTestSupport.*;

public final class SettingsTerminalPreviewSmoke {
    private static void check(boolean pass,String detail) {
        if (!pass) throw new AssertionError(detail);
    }

    public static void main(String[] args) throws Exception {
        Ui.install();
        var dir=Files.createTempDirectory(Path.of("build"),"preview-settings-");
        var closed=new CountDownLatch(1);
        var adminCalls=new AtomicInteger();
        try {
            var store=new StateStore(dir);
            KioskMode.setTestOverride(false);
            KioskMode.setTestToggleHandler(enabled -> {
                adminCalls.incrementAndGet();
                KioskMode.setTestOverride(enabled);
                return true;
            });
            var state=Main.demoState(23);
            Workspace w=fx(() -> {
                var window=new Workspace(store,state,Path.of("scripts","credential-store.ps1"),true);
                window.onClosed(closed::countDown);
                return window;
            });
            try {
                fx(() -> {
                    w.preferences("Appearance");
                    var settings=w.tutorialPreferences();
                    settings.themeCombo().setValue(AppTheme.Light);
                    var stage=settings.dialog();
                    stage.setWidth(stage.getMinWidth());
                    stage.setHeight(stage.getMinHeight());
                    var root=stage.getScene().getRoot();
                    var editor=root.lookup("#prefs-primary-color-editor");
                    var disclosure=(ToggleButton)root.lookup("#prefs-edit-terminal-color");
                    check(editor!=null && !editor.isVisible() && !editor.isManaged()
                                    && disclosure.isVisible() && disclosure.isFocusTraversable() && !settings.paletteCombo().isDisabled(),
                            "Presets and an accessible disclosure should be available while the editor takes no space");
                    editorSnapshot(settings,disclosure,"appearance-color-collapsed");
                    String inherited=w.appearanceSettings().terminalPalette();
                    settings.gradientCheck().fire();
                    settings.themeCombo().setValue(AppTheme.Charcoal);
                    check(!settings.gradientCheck().isSelected() && w.appearanceSettings().terminalPalette().equals(inherited),
                            "Theme change re-enabled gradients or overwrote untouched terminal ink");
                    disclosure.fire();
                    check(editor.isVisible() && editor.isManaged() && w.appearanceSettings().terminalPalette().equals(inherited),
                            "Revealing the color picker should not change the palette");
                    editorSnapshot(settings,settings.primaryHex(),"appearance-color-expanded");
                    settings.primaryHex().setText("#548DC4");
                    check(settings.paletteCombo().getValue().equals(Preferences.CUSTOM_COLOR)
                            && w.appearanceSettings().terminalPalette().equals("#548DC4"),"Explicit color edit did not select and persist Custom");
                    disclosure.fire();
                    check(!editor.isVisible() && !editor.isManaged() && w.appearanceSettings().terminalPalette().equals("#548DC4"),
                            "Collapsing the editor changed the custom palette or left a gap");
                    settings.paletteCombo().setValue("Ice");
                    settings.paletteCombo().setValue(Preferences.CUSTOM_COLOR);
                    check(editor.isVisible() && editor.isManaged(),"Choosing Custom color did not reveal its controls");
                    settings.primaryHex().setText("#548DC4");
                    return null;
                });
                await(() -> store.load().appearance().terminalPalette().equals("#548DC4")
                        && store.load().appearance().flatThemes().containsAll(List.of(AppTheme.values())),"Appearance did not reach disk");
                fx(() -> {
                    var settings=w.tutorialPreferences();
                    settings.select("Profiles");
                    var editor=settings.profiles;
                    editor.addButton().fire();
                    for (var item:List.of("red","green screen","orange pane","the IndiGo one","Redwood","screening")) {
                        editor.nameField().setText(item);
                        check(w.profileList().getLast().theme().equals(Profile.seedPalette(item)),"Name seed not applied for "+item);
                    }
                    check(Profile.seedPalette("red").equals("Crimson vivid") && Profile.seedPalette("green screen").equals("OLED green")
                            && Profile.seedPalette("orange pane").equals("Amber") && Profile.isCustomColor(Profile.seedPalette("the IndiGo one"))
                            && Profile.seedPalette("Redwood").equals(Profile.INHERIT_PALETTE),"Wrong palette or accidental substring match");
                    editor.terminalColorCombo().setValue("Ice");
                    editor.nameField().setText("green screen");
                    check(w.profileList().getLast().theme().equals("Ice"),"A name replaced the explicit color");
                    check(!editor.retryButton().isVisible(),"A manual save control is visible after valid edits");
                    settings.select("General");
                    return null;
                });
                await(() -> !w.settingsSaving(),"Profile and appearance autosave did not settle");
                var buttons=fx(() -> {
                    var root=w.tutorialPreferences().dialog().getScene().getRoot();
                    var admin=(Button)root.lookup("#prefs-kiosk-toggle");
                    var personal=(Button)root.lookup("#prefs-personal-kiosk");
                    check(!personal.isVisible(),"Personal kiosk was exposed by default");
                    admin.arm();
                    admin.disarm();
                    return List.of(admin,personal);
                });
                Thread.sleep(3200);
                fx(() -> {
                    check(!buttons.get(1).isVisible(),"Releasing before three seconds did not cancel the hold");
                    buttons.getFirst().arm();
                    return null;
                });
                await(() -> buttons.get(1).isVisible(),5,"Three-second hold never revealed Personal Kiosk Mode");
                fx(() -> {
                    buttons.getFirst().fire(); // Normal button release would fire before disarming.
                    buttons.getFirst().disarm();
                    buttons.get(1).fire();
                    var exit=(MenuItem)field(w,"exitKioskItem");
                    check(w.kioskActive() && !KioskMode.isEnabled() && adminCalls.get()==0
                            && exit.getText().equals("Exit Personal Kiosk Mode"),"Personal kiosk touched managed policy or has no ordinary exit");
                    int panes=w.sessionPanes().size();
                    w.closePane(w.active());
                    w.preferences("General");
                    check(w.sessionPanes().size()==panes && w.tutorialPreferences()==null,"Personal kiosk did not lock workspace controls");
                    exit.fire();
                    check(!w.kioskActive() && adminCalls.get()==0,"Personal exit attempted administrator changes");
                    check(w.enterPersonalKiosk(),"Fixture could not reenter personal kiosk");
                    KioskMode.setTestOverride(true);
                    check(!w.enterPersonalKiosk() && exit.getText().equals("Disable Kiosk Mode..."),"Managed kiosk was downgraded or could expose personal mode");
                    w.disableKioskModePrompt();
                    check(!w.kioskActive() && adminCalls.get()==1,"Managed kiosk did not use its administrator path");
                    return null;
                });
                fx(() -> {
                    var leaves=w.currentLayout().leaves();
                    w.setLayoutForTest(new Layout.Split(true,.5,leaves.get(0),
                            new Layout.Split(false,.5,leaves.get(1),leaves.get(2))));
                    var retained=w.sessionPanes().stream().filter(p -> p.id().equals(leaves.get(1).pane())).findFirst().orElseThrow();
                    var removed=w.sessionPanes().stream().filter(p -> p.id().equals(leaves.get(0).pane())).findFirst().orElseThrow();
                    w.activate(retained);
                    w.closePane(removed);
                    check(w.currentLayout() instanceof Layout.Split split && split.horizontal()
                            && split.leaves().equals(leaves.subList(1,3)) && w.active()==retained,
                            "Reducing three panes to two did not preserve side-by-side order and focus");
                    return null;
                });
            } finally {
                fxRun(() -> w.close(true));
                check(closed.await(5,TimeUnit.SECONDS),"Fixture workspace did not close");
            }
        } finally {
            KioskMode.setTestToggleHandler(null);
            KioskMode.setTestOverride(null);
            deleteTree(dir);
            Ui.finishTestRun();
        }
        System.out.println("Settings preview passed: appearance, profile colors, personal/managed kiosk, and pane collapse.");
    }

    private static void editorSnapshot(Preferences settings,javafx.scene.Node rightmost,String name) throws Exception {
        var stage=settings.dialog();
        layout(stage);
        var root=stage.getScene().getRoot();
        var image=snapshot(root,1.25);
        var bounds=boundsIn(rightmost,root);
        check(bounds.width>0 && bounds.x+bounds.width<=stage.getWidth(),
                "Terminal color control is clipped at the minimum Settings width");
        String evidence=System.getProperty("fish.settings.evidence");
        if (evidence!=null) {
            Path directory=Files.createDirectories(Path.of(evidence));
            javax.imageio.ImageIO.write(image,"png",directory.resolve(name+".png").toFile());
        }
    }
}
