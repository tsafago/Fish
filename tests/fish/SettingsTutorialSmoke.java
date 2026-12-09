package fish.ui;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import fish.model.*;
import fish.update.*;

/** Shipped JavaFX constructors/actions, isolated configuration, injected metadata, and no desktop/auth/install access. */
public final class SettingsTutorialSmoke {
    private static int checks;
    private static Path evidence;
    private static void check(boolean value,String message) { checks++; if (!value) throw new AssertionError(message); }
    private static Object field(Object owner,String name) throws Exception { return FxTestSupport.field(owner,name); }
    private static <T> T edt(Callable<T> action) throws Exception { return FxTestSupport.fx(action); }
    private static void await(Callable<Boolean> action,String message) throws Exception { FxTestSupport.await(action,10,message); }
    private static ButtonBase button(Stage stage,String text) { return FxTestSupport.button(stage,text); }
    private static List<Node> children(Stage stage) { return FxTestSupport.children(stage); }
    private static void layout(Workspace w) { FxTestSupport.layout(w); }
    private static void dragDivider(Workspace w,boolean horizontal) {
        Node divider=Objects.requireNonNull(w.tutorialDivider(horizontal));
        var split=(Workspace.WorkspaceSplit)divider.getParent();
        divider.getOnMousePressed().handle(null);
        w.resizeDividerLive(split,split.getDividerLocation()+25);
        divider.getOnMouseReleased().handle(null);
    }
    private static void layout(Stage s) { FxTestSupport.layout(s); }
    private static void snapshot(Stage window,String name) throws Exception {
        if (evidence==null) return;
        FxTestSupport.writeSnapshot(window.getScene().getRoot(),1.0,evidence.resolve(name+".png"));
    }
    private static TutorialDialog guide(Workspace workspace) throws Exception { return (TutorialDialog)field(workspace,"tutorial"); }
    private static int step(Workspace workspace) throws Exception { return (int)field(guide(workspace),"step"); }
    private static void rejects(StateStore store,Properties properties,String message) throws Exception {
        try { store.decode(properties); } catch (IOException expected) { checks++; return; } throw new AssertionError(message);
    }

    private static final class Http implements Updates.Transport {
        final AtomicInteger checks=new AtomicInteger(),downloads=new AtomicInteger();
        final byte[] metadata;
        Http() {
            Map<String,Object> release=MaintenanceSmoke.release(MaintenanceSmoke.futureVersion(),true);
            release.put("body","## Readable release notes\n\n**Bold**, *emphasis*, and `code`.\n\n- First change\n- Second change\n\n"
                    +"```text\nnot an executable command\n```\n\n[Project](https://github.com/tsafago/Fish)\n\n"
                    +"<script>alert('untrusted')</script>\n\n![No remote image](https://example.invalid/private.png)");
            metadata=ConfigSchema.json(List.of(release)).getBytes(StandardCharsets.UTF_8);
        }
        @Override public void fetch(URI uri,OutputStream out,long limit,Updates.Cancel cancel,java.util.function.LongConsumer progress) throws IOException {
            cancel.check(); if (!uri.equals(Updates.API)) { downloads.incrementAndGet(); throw new AssertionError("Unexpected download"); }
            checks.incrementAndGet(); out.write(metadata); progress.accept(metadata.length);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final StateStore store;
        final Workspace workspace;
        final Http http=new Http();
        final CountDownLatch closed=new CountDownLatch(1);
        Fixture(Path root,String name,boolean incompletePassword) throws Exception {
            Path directory=Files.createDirectory(root.resolve(name)); store=new StateStore(directory);
            Profile first=incompletePassword ? new Profile(UUID.randomUUID(),"Incomplete","127.0.0.1",9,"","",true,true,
                    "37","Phosphor","None",1,Map.of(),"") : new Profile(UUID.randomUUID(),"Synthetic workstation","",23,"","",false,false,
                    "37","Phosphor","None",1,Map.of(),"",null,Profile.Authentication.KERBEROS,"");
            Profile second=Profile.createKerberos("Other workstation");
            StateStore.State state=new StateStore.State(List.of(first,second),new Layout.Leaf(UUID.randomUUID(),first.id()),1060,740,
                    AppTheme.Charcoal,first.id(),Map.of(),true,Appearance.defaults(),StateStore.Tutorial.SKIPPED,incompletePassword,
                    new UpdateSettings(false,UpdateSettings.Channel.PREVIEW_PATCHES,""));
            store.save(state);
            workspace=edt(() -> {
                Updates.Platform platform=new Updates.Platform() {
                    @Override public void inspectAndMark(Path file) { throw new AssertionError("No installer inspection expected"); }
                    @Override public void launch(Path file,String hash,long pid,Path data) { throw new AssertionError("No installer execution"); }
                };
                Workspace w=new Workspace(store,state,directory.resolve("absent-credential-helper.ps1"),false,
                        new Updates(http,platform,Files.createDirectory(directory.resolve("staging"))),(owner,message) -> false);
                w.onClosed(closed::countDown); layout(w); return w;
            });
        }
        @Override public void close() throws Exception {
            edt(() -> {
                Preferences p=workspace.tutorialPreferences();
                if (p!=null) {
                    ((Button)field(p,"reloadButton")).fire();
                    UsabilityIterationSmoke.settle(() -> !p.saving(),"Settings teardown did not settle");
                    p.forceDispose();
                }
                workspace.close(false); return null;
            });
            check(closed.await(10,TimeUnit.SECONDS),"Workspace closed and persisted");
        }
    }

    private static void migration(Path root) throws Exception {
        StateStore.State base=StateStore.freshState();
        try (StateStore store=new StateStore(Files.createDirectory(root.resolve("format")))) {
            Properties old=StateStore.properties(base); old.remove("appearance.cursorStyle"); old.setProperty("version","12"); old.setProperty("connectOnStartup","false");
            old.remove("windows"); old.remove("info.footerDevice");
            old.remove("addProfile"); old.remove("savedLayouts"); old.remove("selectedLayout");
            old.setProperty("binding.Preferences...","ctrl COMMA\nctrl F1@numpad");
            old.setProperty("binding.Fonts...","ctrl shift F2@right"); old.setProperty("binding.Shortcuts...","ctrl shift F3");
            old.setProperty("binding.Host F13","ENTER@numpad\nctrl F4");
            StateStore.State migrated=store.decode(old);
            check(!migrated.connectOnStartup(),"Explicit old startup off remains off");
            check(migrated.profiles().equals(base.profiles()) && migrated.layout().equals(base.layout()),"Profile identities and layout retained");
            Map<KeyChord,String> map=KeyBindings.effective(migrated.shortcuts());
            for (String chord:List.of("ctrl COMMA","ctrl F1@numpad","ctrl shift F2@right","ctrl shift F3"))
                check(map.get(KeyChord.parse(chord)).equals(Shortcuts.SETTINGS),"Exact old settings alias preserved: "+chord);
            check(migrated.shortcuts().keySet().stream().noneMatch(Shortcuts.SETTINGS_ALIASES::contains),"One live settings action");
            check(migrated.keyboardRecovery().get("binding.Preferences...").equals(old.getProperty("binding.Preferences...")),"Original multiline binding retained exactly");
            check(KeyboardMigration.report(migrated.keyboardRecovery()).contains("ctrl F1@numpad"),"Recovery appears in actual editor report");
            check(migrated.shortcuts().get("Host F13").equals(old.getProperty("binding.Host F13")),"Host multiline identities untouched");
            store.save(migrated); check(store.load().equals(migrated),"Format 13 full roundtrip");
            Properties off=StateStore.properties(base); off.remove("appearance.cursorStyle"); off.setProperty("version","12"); old.setProperty("binding.Preferences...","");
            off.setProperty("binding.Preferences...","");
            off.remove("windows"); off.remove("info.footerDevice");
            off.remove("addProfile"); off.remove("savedLayouts"); off.remove("selectedLayout");
            check(!KeyBindings.effective(store.decode(off).shortcuts()).containsKey(KeyChord.parse("ctrl COMMA")),"Explicit settings unbinding does not resurrect");
            Properties claimed=StateStore.properties(base); claimed.remove("appearance.cursorStyle"); claimed.setProperty("version","12"); claimed.setProperty("binding.Copy selection / screen","ctrl COMMA");
            claimed.remove("windows"); claimed.remove("info.footerDevice");
            claimed.remove("addProfile"); claimed.remove("savedLayouts"); claimed.remove("selectedLayout");
            check(KeyBindings.effective(store.decode(claimed).shortcuts()).get(KeyChord.parse("ctrl COMMA")).equals("Copy selection / screen"),"Other custom owner remains intact");
            Properties relabeled=StateStore.properties(migrated); relabeled.setProperty("version","12");
            rejects(store,relabeled,"Format 13 cannot be relabeled as 12");
            Properties invalid=StateStore.properties(base); invalid.setProperty("binding.Fonts...","ctrl F1");
            rejects(store,invalid,"Old titles are recovery only in format 13");
            check(StateStore.freshState().connectOnStartup(),"Actual new-workspace initializer enables startup");
            check(Profile.create("Password").automaticSignOn() && Profile.create("Password").rememberPassword(),"Actual new-password factory enables recommended options");
        }
    }

    private static void topology(Fixture fixture) throws Exception {
        Workspace w=fixture.workspace;
        MenuBar menus=(MenuBar)field(w,"menuBar");
        check(menus.getMenus().stream().map(Menu::getText).toList()
                .equals(List.of("Session","Edit","Inserts","Panes","View","Host","Help")),"Task-based top-level menus");
        for (Menu menu:menus.getMenus()) {
            for (MenuItem entry:menu.getItems()) {
                if (entry instanceof Menu nested)
                    check(menu.getText().equals("Help") && nested.getText().equals("Tutorials") && nested.getItems().size()==6,
                            "Only meaningful Tutorials submenu remains");
                if (entry.getProperties().get("fish.command") instanceof AppCommand action)
                    check(!Shortcuts.SETTINGS_ALIASES.contains(action.title)
                            && (!action.title.equals(Shortcuts.SETTINGS) || menu.getText().equals("Edit")),"Settings is only under Edit");
            }
        }
        for (MenuItem entry:w.paneMenu(w.active()).getItems())
            check(!(entry.getProperties().get("fish.command") instanceof AppCommand command)
                    || !Shortcuts.SETTINGS_ALIASES.contains(command.title),"No context appearance launcher");
        long visible=FxTestSupport.children(w).stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getProperties().get("fish.command") instanceof AppCommand command && command.title.equals(Shortcuts.SETTINGS)).count();
        check(visible==0,"No top-level Settings button");
        WindowChrome chrome=(WindowChrome)field(w,"chrome");
        HBox tools=(HBox)field(chrome,"tools");
        check(tools.getChildren().size()==3
                && tools.getChildren().get(0) instanceof ComboBox<?> && tools.getChildren().get(1) instanceof Separator
                && tools.getChildren().get(2) instanceof Button addBtn
                && addBtn.getProperties().get("fish.command") instanceof AppCommand cmd && cmd.title.equals("Add pane"),
                "Only profile/+ split-pill follows all menus without a leading separator before reserved drag space and window controls");
        check(menus.getMenus().get(1).getItems().stream()
                .filter(item -> item.getProperties().get("fish.command") instanceof AppCommand action && action.title.equals(Shortcuts.SETTINGS)).count()==1,
                "Exactly one Edit Settings entry");
        AppCommand settings=w.commands().stream().filter(c -> c.title.equals(Shortcuts.SETTINGS)).findFirst().orElseThrow();
        settings.execute();
        Preferences p=w.tutorialPreferences(); check(p!=null && p.category().equals("Appearance"),"Actual Settings action opens Appearance controls");
        check(fixture.http.checks.get()==0,"Constructing Appearance sends no metadata request");
        check(w.preferencesDialog("Appearance")==p.dialog(),"Same Settings dialog reused");
        @SuppressWarnings("unchecked") ListView<String> nav=(ListView<String>)field(p,"navigation");
        check(List.copyOf(nav.getItems()).equals(List.of("Appearance","Profiles","Shortcuts","Keyboard Shortcuts","General","Updates")),
                "Direct understandable category index");
        for (String control:List.of("theme","palette","font","header","footer","outline"))
            check(p.tutorialTarget(control)!=null,"Real inline Appearance control: "+control);
        for (String title:List.of("Copy selection / screen","Paste into fields","Add pane","Zoom in")) {
            AppCommand command=w.commands().stream().filter(c -> c.title.equals(title)).findFirst().orElseThrow();
            String primary=command.primaryShortcut();
            check(!primary.isEmpty() && !primary.contains(" / "),"One primary accelerator: "+title);
        }
        check(w.shortcutLabel("Copy selection / screen").equals(KeyChord.parse("ctrl C").label()),"Common Copy chord is primary");
        p.select("Profiles"); check(p.profiles.getParent()!=null && button(p.dialog(),"New profile")!=null,"Actual profile editor inline, not a launcher");
        ComboBox<String> profilePalette=p.profiles.terminalColorCombo();
        check(Preferences.paletteLabel("Orchid").equals("Purple")
                && Preferences.paletteLabel("Crimson vivid").equals("Vivid red")
                && Preferences.paletteLabel("Amber").equals("Soft orange"),"Familiar color labels leave stored palette keys intact");
        Profile other=w.profileList().getLast();
        profilePalette.setValue("Amber");
        p.profiles.terminalEffectCombo().setValue("Soft glow");
        check(w.profileList().getFirst().theme().equals("Amber"),"Profiles saves its own palette override");
        check(w.profileList().getFirst().effect().equals("Soft glow") && w.profileList().getLast().equals(other),
                "Profile appearance edits cannot touch another profile");
        p.profiles.terminalEffectCombo().setValue("None");
        profilePalette.setValue(Profile.INHERIT_PALETTE);
        p.select("Appearance");
        check(p.paletteCombo().getAccessibleText().equals("Default terminal color")
                && !p.paletteCombo().getItems().contains(Profile.INHERIT_PALETTE),
                "Appearance directly edits the default palette, not a workstation");
        p.paletteCombo().setValue("Orchid");
        check(w.active().terminalPalette().equals("Orchid") && w.active().profile().theme().equals(Profile.INHERIT_PALETTE),
                "Editing the default updates an inheriting pane without replacing the sentinel");
        profilePalette.setValue("Mint");
        check(w.active().terminalPalette().equals("Mint") && w.appearanceSettings().terminalPalette().equals("Orchid"),
                "A profile override does not replace the default");
        p.paletteCombo().setValue(Preferences.CUSTOM_COLOR);
        p.primaryHue().setValue(262);
        check(w.active().terminalPalette().equals("Mint") && w.appearanceSettings().terminalPalette().equals(
                Profile.formatCustomColor(java.awt.Color.HSBtoRGB(262/360f,.72f,.93f))),
                "Custom default RGB persists in the shared setting without replacing a profile override");
        profilePalette.setValue("Phosphor");
        p.select("Profiles");
        @SuppressWarnings("unchecked") ComboBox<Profile.Authentication> auth=(ComboBox<Profile.Authentication>)field(p.profiles,"authentication");
        auth.setValue(Profile.Authentication.PASSWORD);
        check(((CheckBox)field(p.profiles,"automatic")).isSelected() && ((CheckBox)field(p.profiles,"remember")).isSelected(),"First password-mode switch enables creation defaults");
        ((CheckBox)field(p.profiles,"remember")).setSelected(false); auth.setValue(Profile.Authentication.KERBEROS); auth.setValue(Profile.Authentication.PASSWORD);
        check(!((CheckBox)field(p.profiles,"remember")).isSelected(),"Mode toggling retains the user's later off choice");
        p.closeSettings();
        UsabilityIterationSmoke.settle(p::ended,"Profile mode edits did not finish saving");
        StateStore.State saved=fixture.store.load();
        check(saved.appearance().terminalPalette().equals(Profile.formatCustomColor(java.awt.Color.HSBtoRGB(262/360f,.72f,.93f)))
                && saved.profiles().getFirst().theme().equals("Phosphor")
                && saved.profiles().getLast().equals(other),"Default RGB and explicit palette round-trip independently");
    }

    private static void compactSettings(Fixture fixture) throws Exception {
        Preferences p=new Preferences(fixture.workspace,"General");
        try {
            Stage stage=p.dialog();
            stage.setWidth(stage.getMinWidth());
            stage.setHeight(stage.getMinHeight());
            Ui.setScaleOverride(1.5);
            layout(stage);
            ComboBox<?> shortcut=(ComboBox<?>)p.tutorialTarget("startup-layout");
            HBox row=(HBox)shortcut.getParent();
            Label label=(Label)row.getChildren().getFirst();
            Node leader=row.lookup(".fish-setting-leader");
            check(label.getLabelFor()==shortcut && leader!=null && leader.isVisible()
                            && label.getBoundsInParent().getMaxX()<=leader.getBoundsInParent().getMinX()
                            && leader.getBoundsInParent().getMaxX()<=shortcut.getLayoutX()
                            && shortcut.getBoundsInParent().getMaxX()<=row.getWidth()+.5,
                    "Default Fish shortcut label, leader, and selector fit the minimum-width General form");
            check(children(stage).stream().noneMatch(n -> n instanceof Label l && l.getText().startsWith("If a chosen Desktop shortcut")),
                    "The startup selector has no redundant helper paragraph");
            if (evidence!=null) FxTestSupport.writeSnapshot(stage.getScene().getRoot(),1.5,evidence.resolve("general-min-150.png"));
            p.select("Appearance"); layout(stage);
            if (evidence!=null) FxTestSupport.writeSnapshot(stage.getScene().getRoot(),1.5,evidence.resolve("appearance-min-150.png"));
            p.select("Profiles"); layout(stage);
            if (evidence!=null) FxTestSupport.writeSnapshot(stage.getScene().getRoot(),1.5,evidence.resolve("profiles-min-150.png"));
        } finally { Ui.setScaleOverride(0); p.forceDispose(); }
    }

    private static void tutorials(Fixture fixture) throws Exception {
        Workspace w=fixture.workspace; int profilesBefore=w.profileList().size();
        w.openTutorial(TutorialDialog.Guide.GETTING_STARTED,true);
        check(guide(w).card().getScene()==w.scene(),"Tutorial shares the interactive workspace");
        guide(w).nextButton().fire(); check(step(w)==1,"Next advances without host/auth activity");
        w.executeCommand("Add pane"); check(step(w)==2 && w.sessionPanes().size()==1,"Actual Add action progresses intro and reuses a pristine tile");
        w.executeCommand("Add pane");
        ((Button)w.active().tutorialCloseTarget()).fire(); check(step(w)==3 && w.sessionPanes().size()==1,"Actual X progresses intro");
        w.executeCommand(Shortcuts.SETTINGS); check(step(w)==4,"Actual Settings route progresses intro");
        check(w.profileList().size()==profilesBefore && !w.active().busy(),"Intro never creates a profile or connects secretly");
        guide(w).closeButton().fire(); check(w.tutorialStatus()==StateStore.Tutorial.SKIPPED && guide(w).ended(),"X ends the guide");

        w.openTutorial(TutorialDialog.Guide.APPEARANCE,false); w.preferences("Appearance");
        Preferences p=w.tutorialPreferences(); check(step(w)==1 && p.category().equals("Appearance"),"Guide opens actual Appearance category");
        ComboBox<?> app=(ComboBox<?>)field(p,"theme");
        check(app.getItems().subList(0,4).equals(List.of(AppTheme.System,AppTheme.Light,AppTheme.Charcoal,AppTheme.Graphite))
                && AppTheme.Charcoal.toString().equals("Dark"),"System, Light and Dark precede named themes");
        app.getSelectionModel().select((app.getSelectionModel().getSelectedIndex()+1)%AppTheme.values().length);
        check(step(w)==2,"Actual theme selection progresses");
        ComboBox<?> palette=(ComboBox<?>)field(p,"palette"); palette.getSelectionModel().select((palette.getSelectionModel().getSelectedIndex()+1)%palette.getItems().size());
        check(step(w)==3,"Actual palette selection progresses");
        ((ComboBox<?>)field(p,"family")).getSelectionModel().select(1); check(step(w)==4,"Actual font selection progresses");
        ((CheckBox)p.tutorialTarget("header")).fire(); check(step(w)==5,"Actual header control progresses");
        ((CheckBox)p.tutorialTarget("footer")).fire(); check(step(w)==6,"Actual footer control progresses");
        p.tutorialTarget("theme"); layout(p.dialog()); snapshot(p.dialog(),"appearance-top");
        snapshot(p.dialog(),"appearance-info");
        UsabilityIterationSmoke.settle(() -> !p.saving(),"Appearance did not autosave");
        check(!guide(w).ended(),"Autosave does not dismiss the last tutorial step");
        guide(w).nextButton().fire();
        check(guide(w).ended() && !p.ended(),"Finish closes only the guide");
        check(w.profileList().get(1).theme().equals(Profile.INHERIT_PALETTE),"Appearance does not silently recolor every profile");

        w.openTutorial(TutorialDialog.Guide.NEW_PROFILE,false); w.preferences("Profiles");
        check(step(w)==1,"Profile guide selects actual inline editor");
        button(p.dialog(),"New profile").fire(); check(step(w)==2 && w.profileList().size()==profilesBefore+1,"New creates one profile");
        @SuppressWarnings("unchecked") ComboBox<Profile.Authentication> auth=(ComboBox<Profile.Authentication>)field(p.profiles,"authentication");
        ((TextField)field(p.profiles,"host")).setText("127.0.0.1"); check(step(w)==3,"Actual host edit progresses");
        auth.setValue(Profile.Authentication.PASSWORD);
        ((TextField)field(p.profiles,"username")).setText("FIXTURE");
        guide(w).nextButton().fire();
        check(step(w)==4,"Guide accepts either authentication method");
        p.profiles.deviceField().setText("DSP1"); check(step(w)==5,"Editing optional device progresses");
        snapshot(p.dialog(),"profiles-inline");
        guide(w).nextButton().fire();
    }

    private static void keyboardAndPanes(Fixture fixture) throws Exception {
        Workspace w=fixture.workspace; Preferences p=w.tutorialPreferences();
        check(guide(w).ended() && w.profileList().size()==3,"Autosave keeps one new profile, with no password/ticket operation");
        check(p.profiles.profileListView().getItems().size()==3,"New profile immediately available in the profile editor");

        w.openTutorial(TutorialDialog.Guide.KEYBOARD,false); w.preferences("Keyboard Shortcuts");
        check(step(w)==1,"Guide opens actual Keyboard Shortcuts");
        KeyboardEditor keyboard=(KeyboardEditor)field(p,"keyboard");
        ((TextField)field(keyboard,"search")).setText("Zoom in"); check(step(w)==2,"Actual search progresses");
        @SuppressWarnings("unchecked") TableView<KeyboardEditor.ActionBindingRow> table=(TableView<KeyboardEditor.ActionBindingRow>)field(keyboard,"table");
        table.getSelectionModel().clearSelection(); table.getSelectionModel().select(0);
        check(step(w)==3,"Actual row selection progresses");
        keyboard.replaceKeys("ctrl shift F9\nctrl shift F10"); check(step(w)==4,"Actual valid multiline edit progresses");
        check(table.getItems().getFirst().effective.get().startsWith(KeyChord.parse("ctrl shift F9").label()),"Effective table retains the primary/chord-list order");
        p.dialog().setWidth(760); p.dialog().setHeight(560); layout(p.dialog()); snapshot(p.dialog(),"keyboard");
        Preferences keysEditor=p;
        UsabilityIterationSmoke.settle(() -> !keysEditor.saving(),"Keyboard edits did not autosave");
        guide(w).nextButton().fire();
        check(guide(w).ended(),"Finish completes keyboard guide after autosave");
        check(w.shortcutLabel("Zoom in").equals(KeyChord.parse("ctrl shift F9").label()),"Custom first chord is primary, not lexical sorting");
        check(KeyChord.list(w.shortcutOverrides().get("Zoom in")).contains(KeyChord.parse("ctrl shift F10")),"Alternative remains fully editable");
        p.closeSettings();

        w.openTutorial(TutorialDialog.Guide.PANES,false); w.executeCommand("Add pane"); layout(w); check(step(w)==1,"Pane guide progresses actual add");
        dragDivider(w,true); check(step(w)==2,"Resizing columns progresses");
        List<SessionPane> pair=w.sessionPanes(); w.dock(pair.getFirst().id(),pair.getLast().id(),Layout.Dock.TOP);
        layout(w); check(step(w)==3,"Actual top-edge placement progresses");
        dragDivider(w,false); check(step(w)==4,"Resizing rows progresses");
        List<SessionPane> order=w.sessionPanes(); w.dock(order.get(0).id(),order.get(1).id(),Layout.Dock.CENTER);
        check(step(w)==5,"Only an actual swap progresses");
        w.preferences("General"); p=w.tutorialPreferences();
        ((CheckBox)p.tutorialTarget("startup")).fire(); check(step(w)==6,"Actual startup control progresses");
        Preferences startupEditor=p; UsabilityIterationSmoke.settle(() -> !startupEditor.saving(),"Startup setting did not autosave");
        snapshot(guide(w).hostStage(),"tutorial");
        w.executeCommand("Fit host screen"); check(step(w)==7,"Actual Fit advances to reusable shortcuts");
        w.preferences("Shortcuts");
        ((TextField)p.tutorialTarget("shortcut-name")).setText("Tutorial synthetic shortcut");
        ((Button)p.tutorialTarget("shortcut-create")).fire();
        UsabilityIterationSmoke.settle(() -> !w.exportingShortcut(),"Shortcut export did not finish");
        guide(w).nextButton().fire();
        check(guide(w).ended(),"The primary action finishes the pane guide");

        for (TutorialDialog.Guide type:TutorialDialog.Guide.values()) {
            int count=w.profileList().size(); w.openTutorial(type,false); check(step(w)==0,"Replay restarts "+type);
            check(FxTestSupport.children(guide(w).card()).stream().filter(Button.class::isInstance).count()==2,
                    "Only Next and the title-bar X in "+type);
            guide(w).nextButton().fire(); check(step(w)==1,"Next advances in "+type);
            guide(w).closeButton().fire(); check(w.profileList().size()==count,"Replay and close cause no profile changes");
        }
        p.closeSettings();
        Preferences last=p; UsabilityIterationSmoke.settle(last::ended,"Startup option did not finish saving");
    }

    public static void main(String[] args) throws Exception {
        Ui.install(); String path=System.getProperty("fish.test.evidence","");
        if (!path.isBlank()) { evidence=Path.of(path); Files.createDirectories(evidence); }
        edt(() -> {
            CheckBox disabled=new CheckBox("Inactive setting choices"); disabled.setDisable(true);
            javafx.scene.layout.StackPane holder=new javafx.scene.layout.StackPane(disabled);
            javafx.scene.Scene sc=new javafx.scene.Scene(holder,250,36);
            sc.getStylesheets().setAll(Ui.activeStylesheetUrl());
            holder.applyCss(); holder.layout();
            var image=FxTestSupport.snapshot(holder,1.0);
            check(image.getWidth()==250,"Disabled JavaFX checkbox renders cleanly with theme CSS");
            return null;
        });
        Path root=Files.createTempDirectory("Fish-settings-tutorial-fixtures-");
        try (ShortcutFixture ignored=new ShortcutFixture(root.resolve("shell-folders"))) {
            migration(root);
            try (Fixture fixture=new Fixture(root,"flows",false)) {
                edt(() -> { topology(fixture); compactSettings(fixture); tutorials(fixture); return null; });
                await(() -> !fixture.workspace.tutorialPreferences().saving(),"Profile autosave did not settle");
                edt(() -> { keyboardAndPanes(fixture); fixture.workspace.preferences("Updates"); return null; });
                await(() -> !button(fixture.workspace.tutorialPreferences().dialog(),"Update...").isDisabled(),"Injected release notes did not arrive");
                edt(() -> {
                    Preferences p=fixture.workspace.tutorialPreferences();
                    MarkdownView markdown=children(p.dialog()).stream().filter(MarkdownView.class::isInstance).map(MarkdownView.class::cast).findFirst().orElseThrow();
                    String html=markdown.htmlSnapshot();
                    check(html.contains("<h3") && html.contains("<li") && html.contains("<pre")
                            && html.contains("<strong>") && html.contains("<em>") && html.contains("<a href="),
                            "Actual update pane renders headings, lists, code, emphasis and links: "+html);
                    check(!html.contains("<script>") && !html.contains("<img"),"Untrusted HTML/images are not executable or loaded");
                    check(!MarkdownView.safeLink(URI.create("file:///C:/private")) && !MarkdownView.safeLink(URI.create("https://user:password@example.invalid")),"Unsafe explicit links rejected");
                    check(fixture.http.downloads.get()==0,"Rendering and guides perform no downloads");
                    snapshot(p.dialog(),"updates"); p.forceDispose(); return null;
                });
            }
            try (Fixture fixture=new Fixture(root,"startup-workspace",true)) {
                edt(() -> {
                    fixture.workspace.startup(); SessionPane pane=fixture.workspace.active();
                    check(!pane.busy() && !pane.connected(),"Incomplete startup login remains offline without credential lookup");
                    check(((Label)field(pane,"oia")).getText().contains("Settings > Profiles"),"Startup guidance is actionable");
                    check(!((TransientNotice)field(pane,"noticeOverlay")).isVisible(),"Expected first-start guidance does not flash an alarm");
                    Profile before=pane.profile();
                    Profile off=new Profile(before.id(),before.name(),before.host(),before.port(),"","",false,false,"37","Phosphor","None",1,Map.of(),"");
                    fixture.workspace.putProfile(off);
                    check(!off.duplicate().automaticSignOn() && !off.duplicate().rememberPassword(),"Duplicate retains existing explicit password OFF preferences");
                    ProfilesPage editor=new ProfilesPage(fixture.workspace,off);
                    @SuppressWarnings("unchecked") ComboBox<Profile.Authentication> auth=(ComboBox<Profile.Authentication>)field(editor.editor,"authentication");
                    auth.setValue(Profile.Authentication.KERBEROS);
                    auth.setValue(Profile.Authentication.PASSWORD);
                    check(!((CheckBox)field(editor.editor,"automatic")).isSelected() && !((CheckBox)field(editor.editor,"remember")).isSelected(),
                            "Existing explicit PASSWORD off choices survive mode toggles");
                    snapshot(editor.stage(),"profiles-dialog"); editor.dispose();
                    FxTestSupport.settle(() -> !editor.editor.saving(),"Mode changes did not persist");
                    return null;
                });
            }
            edt(() -> { for (Window window:Window.getWindows()) check(!window.isShowing(),"No desktop window was shown"); return null; });
        } finally {
            FxTestSupport.closeAllWindows();
            FxTestSupport.deleteTree(root);
        }
        System.out.println("Single Settings / inline controls / Markdown / six interactive tutorials / defaults checks passed: "+checks);
        Ui.finishTestRun();
    }
}
