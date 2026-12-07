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
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.scene.paint.Color;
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
                    var scene=stage.getScene();
                    var root=scene.getRoot();
                    Ui.setScaleOverride(1.25);
                    double defaultWidth=scene.getWidth(),defaultHeight=scene.getHeight();
                    check(defaultWidth==980 && defaultHeight==714,"Settings must open at its original size");
                    if (Boolean.getBoolean("fish.settings.evidence.window")) stage.show();
                    stage.setWidth(stage.getMinWidth());
                    stage.setHeight(stage.getMinHeight());
                    layout(stage);
                    var colors=topic(settings,"Terminal colors");
                    var windowLook=topic(settings,"Window appearance");
                    var overview=(javafx.scene.layout.VBox)windowLook.getParent();
                    var rows=overview.getChildren();
                    check(rows.size()==9 && rows.get(1)==windowLook
                                    && List.of(0,2,4,6,8).stream().allMatch(i -> rows.get(i) instanceof javafx.scene.control.Separator),
                            "Appearance should frame its topic list with matching edges and separate the options");
                    var overviewImage=editorSnapshot(settings,colors,"settings-appearance-overview");
                    if (stage.isShowing()) {
                        var header=root.lookup(".fish-dialog-caption");
                        int seam=(int)Math.round(boundsIn(header,root).getMaxY()*1.25);
                        for (int x:List.of(60,120,180)) {
                            int above=overviewImage.getRGB(x,seam-2)&255,below=overviewImage.getRGB(x,seam+2)&255;
                            check(Math.abs(above-below)<=2,"Light rail gradient jumps at the caption seam");
                        }
                    }
                    var lastTopic=topic(settings,"Panes and motion");
                    check(shown(lastTopic) && boundsIn(lastTopic,root).y+boundsIn(lastTopic,root).height<=root.getLayoutBounds().getHeight(),
                            "All four Appearance topics must fit the minimum dialog");
                    mouseClick(windowLook);
                    layout(stage);
                    var back=(Button)root.lookup(".fish-settings-back");
                    check(back.isVisible() && back.getText().equals("Back to Appearance"),"Topic has a named Back action");
                    check(stage.getScene().getFocusOwner()==back && plain(back),"Mouse entry left a persistent highlight on Back");
                    check(root.lookupAll(".fish-setting-row").stream().filter(SettingsTerminalPreviewSmoke::shown)
                            .allMatch(n -> ((javafx.scene.layout.Region)n).getBorder()==null),
                            "A single-section page has unnecessary rules");
                    check(root.lookupAll(".separator").stream().noneMatch(SettingsTerminalPreviewSmoke::shown),
                            "Overview separators must not carry into Window appearance");
                    var themeRow=(javafx.scene.layout.HBox)settings.themeCombo().getParent();
                    var leader=(javafx.scene.layout.Region)themeRow.lookup(".fish-setting-leader");
                    var themeLabel=themeRow.getChildren().getFirst();
                    var theme=settings.themeCombo();
                    check(leader!=null && shown(leader) && leader.isMouseTransparent()
                                    && leader.getBoundsInParent().getMinX()-themeLabel.getBoundsInParent().getMaxX()>=8
                                    && theme.getBoundsInParent().getMinX()-leader.getBoundsInParent().getMaxX()>=8
                                    && Math.abs(leader.getBoundsInParent().getCenterY()-theme.getBoundsInParent().getCenterY())<=1,
                            "The leader should sit centered between a label and its control without intercepting clicks");
                    editorSnapshot(settings,settings.themeCombo(),"settings-window-appearance");
                    if (stage.isShowing()) {
                        stage.setWidth(defaultWidth);
                        stage.setHeight(defaultHeight);
                        editorSnapshot(settings,settings.themeCombo(),"settings-window-appearance-default");
                        stage.setWidth(stage.getMinWidth());
                        stage.setHeight(stage.getMinHeight());
                    }
                    mouseClick(back);
                    layout(stage);
                    check(stage.getScene().getFocusOwner()==windowLook && plain(windowLook),
                            "Mouse Back should restore the origin without a selected-looking ring");
                    pressSpace(windowLook);
                    layout(stage);
                    check(stage.getScene().getFocusOwner()==back && outlined(back),"Keyboard entry did not leave visible focus on Back");
                    pressSpace(back);
                    layout(stage);
                    check(stage.getScene().getFocusOwner()==windowLook && outlined(windowLook),
                            "Keyboard Back did not restore visible focus to the originating topic");
                    var focusStroke=(Color)windowLook.getBorder().getStrokes().getFirst().getTopStroke();
                    var focused=editorSnapshot(settings,windowLook,"settings-keyboard-focus");
                    check(!stage.isShowing() || hasFocusPixels(focused,boundsIn(windowLook,root),focusStroke,1.25),
                            "Keyboard focus ring must be visible in the 125% snapshot");
                    pressSpace(windowLook);
                    layout(stage);
                    mouseClick(back);
                    layout(stage);
                    check(plain(windowLook),"Switching from keyboard to mouse left a stale ring");
                    check(settings.tutorialTarget("font")==settings.familyCombo() && shown(settings.familyCombo()),
                            "Tutorial does not reveal and lay out its real nested control");
                    back.fire();
                    settings.select("Panes");
                    check(root.lookupAll(".fish-settings-current").stream().anyMatch(n ->
                            n instanceof Label label && label.getText().equals("Panes and motion") && shown(label)),
                            "Panes deep link did not land on its topic");
                    back.fire();
                    colors.fire();
                    layout(stage);
                    var editor=root.lookup("#prefs-primary-color-editor");
                    var disclosure=(ToggleButton)root.lookup("#prefs-edit-terminal-color");
                    check(editor!=null && !editor.isVisible() && !editor.isManaged()
                                    && disclosure.isVisible() && disclosure.isFocusTraversable() && !settings.paletteCombo().isDisabled(),
                            "Presets and an accessible disclosure should be available while the editor takes no space");
                    editorSnapshot(settings,disclosure,"appearance-color-collapsed");
                    String inherited=w.appearanceSettings().terminalPalette();
                    settings.gradientCheck().fire();
                    Ui.setScaleOverride(1.5);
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
                    settings.openTopic("Appearance","Window appearance");
                    editorSnapshot(settings,settings.themeCombo(),"settings-window-appearance-dark");
                    return null;
                });
                await(() -> store.load().appearance().terminalPalette().equals("#548DC4")
                        && store.load().appearance().flatThemes().containsAll(List.of(AppTheme.values())),"Appearance did not reach disk");
                fx(() -> {
                    var settings=w.tutorialPreferences();
                    settings.select("Profiles");
                    check(!shown(settings.dialog().getScene().getRoot().lookup(".fish-settings-back")),
                            "Profiles should open its editor directly");
                    var editor=settings.profiles;
                    for (var theme:List.of(AppTheme.Light,AppTheme.Charcoal)) {
                        settings.themeCombo().setValue(theme);
                        layout(settings.dialog());
                        var add=editor.addButton();
                        var list=editor.profileListView();
                        var picker=(javafx.scene.layout.Region)add.getParent();
                        var stroke=picker.getBorder().getStrokes().getFirst();
                        check(stroke.getWidths().getRight()>0 && stroke.getWidths().getLeft()==0
                                        && stroke.getWidths().getTop()==0 && stroke.getWidths().getBottom()==0
                                        && picker.getPadding().getRight()==12,
                                "Profile picker needs just one divider and breathing room to its right");
                        check(add.getText().equals("New profile") && add.getAlignment()==javafx.geometry.Pos.CENTER
                                        && Math.abs(add.getWidth()-list.getWidth())<=.5 && add.getLayoutX()==list.getLayoutX(),
                                "New profile should fill the picker and have a centered label");
                    }
                    editor.addButton().fire();
                    var transport=(Label)field(editor,"transport");
                    var signIn=(javafx.scene.control.ComboBox<?>)field(editor,"authentication");
                    check(editor.kerberos() && !transport.isVisible() && !transport.isManaged(),
                            "Kerberos mode should not show or reserve space for helper text");
                    signIn.getSelectionModel().select(Profile.Authentication.PASSWORD.ordinal());
                    check(transport.isVisible() && transport.isManaged() && transport.getText().contains("read in transit"),
                            "Password mode must retain its unencrypted transport warning");
                    signIn.getSelectionModel().select(Profile.Authentication.KERBEROS.ordinal());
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
                    var hue=editor.terminalColorHue();
                    var grid=(javafx.scene.layout.GridPane)editor.terminalColorCombo().getParent();
                    check(grid.getChildren().stream().noneMatch(javafx.scene.control.Separator.class::isInstance),
                            "Profile form rows should have no separator lines");
                    check(grid.getChildren().stream().anyMatch(n -> n instanceof Label label && label.getText().equals("Custom hue")
                            && label.getLabelFor()==hue && javafx.scene.layout.GridPane.getColumnIndex(label)==0)
                            && javafx.scene.layout.GridPane.getColumnIndex(hue.getParent())==1
                            && hue.isFocusTraversable() && hue.getParent().lookup(".fish-color-hex")==null,
                            "Profile hue must use the form columns, have an accessible label, and omit hex entry");
                    hue.setValue(282);
                    check(editor.terminalColorCombo().getValue().equals(Preferences.CUSTOM_COLOR)
                            && Profile.isCustomColor(w.profileList().getLast().theme()),"Adjusting the profile hue did not save a custom color");
                    editorSnapshot(settings,hue,"settings-profile-dark");
                    check(!editor.retryButton().isVisible(),"A manual save control is visible after valid edits");
                    settings.select("Desktop Shortcuts");
                    var shortcuts=(DesktopShortcutForm)field(settings,"shortcuts");
                    editorSnapshot(settings,settings.tutorialTarget("shortcut-create"),"settings-shortcuts-empty-dark");
                    check(shown(settings.tutorialTarget("shortcut-name")),"Desktop Shortcuts lands on the real current-window form");
                    check(!shown(shortcuts.list) && !shown(shortcuts.signIn),"An empty list should not show saved-item controls");
                    settings.select("Keyboard Shortcuts");
                    var search=(javafx.scene.control.TextField)settings.tutorialTarget("keyboard-search");
                    var keys=(KeyboardEditor)field(settings,"keyboard");
                    editorSnapshot(settings,keys.actionTable(),"settings-keyboard-grid-dark");
                    check(keys.actionTable().lookupAll(".table-row-cell").stream()
                                    .filter(n -> n instanceof javafx.scene.control.TableRow<?> row && !row.isEmpty())
                                    .map(n -> ((javafx.scene.layout.Region)n).getBorder())
                                    .anyMatch(border -> border!=null && border.getStrokes().stream()
                                            .anyMatch(stroke -> stroke.getWidths().getBottom()>0
                                                    && !Color.TRANSPARENT.equals(stroke.getBottomStroke()))),
                            "Keyboard Shortcuts should separate populated rows with table lines");
                    search.setText("Host F12");
                    check(keys.actionTable().getItems().size()==1,"Search did not find the actual terminal action");
                    keys.actionTable().getSelectionModel().selectFirst();
                    editorSnapshot(settings,search,"settings-keyboard-shortcuts-dark");
                    check(shown(search),"Keyboard Shortcuts lands on real searchable bindings");
                    settings.openTopic("General","Workspace maintenance");
                    var stage=settings.dialog();
                    var root=stage.getScene().getRoot();
                    var maintenance=editorSnapshot(settings,settings.tutorialTarget("kiosk"),"settings-workspace-maintenance-dark");
                    var leaders=root.lookupAll(".fish-setting-leader").stream().filter(SettingsTerminalPreviewSmoke::shown).toList();
                    check(leaders.size()==3,"Each primary maintenance action should have its own label leader");
                    if (stage.isShowing()) {
                        check(leaders.stream().allMatch(leader -> hasDottedLeaderPixels(maintenance,boundsIn(leader,root),1.5)),
                                "Workspace maintenance should show readable, separated dots in Dark");
                    }
                    assertCaptionFits(stage);
                    var settingsBody=(javafx.scene.layout.Region)root.lookup(".fish-settings");
                    double bodyMin=settingsBody.getMinWidth();
                    try {
                        settingsBody.setMinWidth(stage.getWidth()+40);
                        layout(stage);
                        assertCaptionFits(stage);
                    } finally {
                        settingsBody.setMinWidth(bodyMin);
                        layout(stage);
                    }
                    return null;
                });
                await(() -> !w.settingsSaving(),"Profile and appearance autosave did not settle");
                fx(() -> {
                    var settings=w.tutorialPreferences();
                    var shortcuts=(DesktopShortcutForm)field(settings,"shortcuts");
                    var first=w.captureShortcut("Morning orders",true);
                    var second=w.captureShortcut("Customer lookup",false);
                    var original=w.state();
                    w.receiveShared(original.withSavedLayouts(List.of(first,second),first.id()));
                    settings.select("Desktop Shortcuts");
                    settings.sharedChanged();
                    check(shown(shortcuts.list) && shortcuts.list.getItems().equals(List.of(first,second)),
                            "Saved section does not show both layouts");
                    editorSnapshot(settings,shortcuts.list,"settings-shortcuts-populated-dark");
                    check(shown(shortcuts.signIn) && shortcuts.signIn.isSelected(),"Saved selection didn't show its sign-in state");
                    shortcuts.list.getSelectionModel().select(second);
                    check(shown(shortcuts.signIn) && !shortcuts.signIn.isSelected(),"Changing selection didn't update the actions");
                    w.receiveShared(original);
                    settings.openTopic("General","Workspace maintenance");
                    return null;
                });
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
                fxRun(() -> Ui.setScaleOverride(0));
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

    private static void mouseClick(Button button) {
        for (var type:List.of(MouseEvent.MOUSE_PRESSED,MouseEvent.MOUSE_RELEASED))
            button.fireEvent(new MouseEvent(type,8,8,8,8,MouseButton.PRIMARY,1,false,false,false,false,
                    type==MouseEvent.MOUSE_PRESSED,false,false,false,false,true,new PickResult(button,8,8)));
    }

    private static void pressSpace(Button button) {
        for (var type:List.of(KeyEvent.KEY_PRESSED,KeyEvent.KEY_RELEASED))
            button.fireEvent(new KeyEvent(type,"","",KeyCode.SPACE,false,false,false,false));
    }

    private static boolean plain(Button button) {
        return !outlined(button)
                && button.getBackground().getFills().stream().allMatch(fill -> Color.TRANSPARENT.equals(fill.getFill()));
    }

    private static boolean outlined(Button button) {
        return button.getBorder()!=null && button.getBorder().getStrokes().stream()
                .anyMatch(stroke -> !Color.TRANSPARENT.equals(stroke.getTopStroke()));
    }

    private static boolean shown(javafx.scene.Node node) {
        for (;node!=null;node=node.getParent()) if (!node.isVisible()) return false;
        return true;
    }

    private static Button topic(Preferences settings,String name) {
        return settings.dialog().getScene().getRoot().lookupAll(".fish-topic-link").stream()
                .filter(n -> n instanceof Button b && b.getAccessibleText().startsWith(name+"."))
                .map(Button.class::cast).findFirst().orElseThrow();
    }

    private static void layout(javafx.stage.Stage stage) {
        if (!stage.isShowing()) {
            FxTestSupport.layout(stage);
            return;
        }
        // A shown Windows stage is wider than its visible client area.
        var root=stage.getScene().getRoot();
        root.applyCss();
        root.layout();
    }

    private static java.awt.image.BufferedImage editorSnapshot(Preferences settings,javafx.scene.Node rightmost,String name) throws Exception {
        var stage=settings.dialog();
        Ui.syncSceneStylesheet(stage.getScene());
        if (stage.isShowing()) {
            long pulseDeadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(64);
            settle(() -> System.nanoTime()>=pulseDeadline,"Settings window did not render a frame");
        }
        layout(stage);
        var root=stage.getScene().getRoot();
        double scale=Ui.scaleOverride();
        var parameters=new javafx.scene.SnapshotParameters();
        parameters.setTransform(javafx.scene.transform.Transform.scale(scale,scale));
        var image=javafx.embed.swing.SwingFXUtils.fromFXImage(root.snapshot(parameters,null),null);
        var bounds=boundsIn(rightmost,root);
        check(bounds.width>0 && bounds.x+bounds.width<=root.getLayoutBounds().getWidth()+.5,
                name+" is clipped at the minimum Settings width");
        String evidence=System.getProperty("fish.settings.evidence");
        if (evidence!=null) {
            Path directory=Files.createDirectories(Path.of(evidence));
            javax.imageio.ImageIO.write(image,"png",directory.resolve(name+".png").toFile());
        }
        return image;
    }

    private static boolean hasFocusPixels(java.awt.image.BufferedImage image,java.awt.Rectangle bounds,Color fill,double scale) {
        int red=(int)Math.round(fill.getRed()*255),green=(int)Math.round(fill.getGreen()*255),blue=(int)Math.round(fill.getBlue()*255);
        int hits=0;
        int xStart=(int)((bounds.x+12)*scale), xEnd=(int)((bounds.x+bounds.width-12)*scale);
        int yStart=Math.max(0,(int)(bounds.y*scale)-2), yEnd=(int)(bounds.y*scale)+4;
        for (int x=xStart;x<xEnd;x++) {
            for (int y=yStart;y<yEnd;y++) {
                int pixel=image.getRGB(x,y);
                if (Math.abs(((pixel>>16)&255)-red)<=30 && Math.abs(((pixel>>8)&255)-green)<=30
                        && Math.abs((pixel&255)-blue)<=30) {
                    hits++;
                    break;
                }
            }
        }
        return hits>=(xEnd-xStart)*.9;
    }

    private static boolean hasDottedLeaderPixels(java.awt.image.BufferedImage image,java.awt.Rectangle bounds,double scale) {
        int xStart=(int)((bounds.x+8)*scale),xEnd=(int)((bounds.x+bounds.width-8)*scale);
        int y=(int)(bounds.y*scale);
        int lit=0;
        for (int x=xStart;x<xEnd;x++) {
            int background=image.getRGB(x,y-4)&255;
            for (int row=y-2;row<=y+3;row++) {
                if (Math.abs((image.getRGB(x,row)&255)-background)>=7) {
                    lit++;
                    break;
                }
            }
        }
        return lit>=(xEnd-xStart)*.08 && lit<(xEnd-xStart)*.6;
    }

    private static void assertCaptionFits(javafx.stage.Stage stage) {
        var scene=stage.getScene();
        var close=(Button)scene.getRoot().lookup(".fish-window-close");
        var control=close.localToScene(close.getLayoutBounds());
        var glyph=close.getGraphic().localToScene(close.getGraphic().getLayoutBounds());
        double right=stage.isShowing() ? scene.getWidth() : stage.getWidth();
        check(Math.abs(right-control.getMaxX())<=2 && glyph.getMaxX()<right
                        && Math.abs(glyph.getCenterX()-control.getCenterX())<=1
                        && Math.abs(glyph.getCenterY()-control.getCenterY())<=1,
                "The Settings close glyph must stay centered fully inside the visible caption: client="+scene.getWidth()
                        +", stage="+stage.getWidth()+", control="+control+", glyph="+glyph);
    }
}
