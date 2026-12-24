package fish.ui;

import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.tn5250j.Session5250;
import org.tn5250j.keyboard.KeyMnemonic;
import fish.demo.DemoHost;
import fish.demo.DemoScreens;
import fish.model.*;
import fish.update.*;

/** Real JavaFX controls in never-shown stages, private state and injected HTTP/install consent/launcher. */
public final class MaintenanceUiSmoke {
    private static int checks;
    private static void check(boolean value,String message) { checks++; if (!value) throw new AssertionError(message); }
    private static Object field(Object owner,String name) throws Exception { return FxTestSupport.field(owner,name); }
    private static void set(Object owner,String name,Object value) throws Exception { FxTestSupport.setField(owner,name,value); }
    private static void invoke(Object owner,String name) throws Exception { FxTestSupport.invoke(owner,name); }
    private static <T> T edt(Callable<T> work) throws Exception { return FxTestSupport.fx(work); }
    private static void await(Callable<Boolean> condition,String message) throws Exception { FxTestSupport.await(condition,10,message); }
    private static ButtonBase button(Stage stage,String text) { return FxTestSupport.button(stage,text); }
    private static ButtonBase button(Parent parent,String text) { return FxTestSupport.button(parent,text); }

    /** One beta release, newer than this build, in an update folder. */
    private static final String NEXT=UpdateShareFixture.futureVersion();
    private static final class PlatformImpl implements Updates.Platform {
        volatile boolean refuse;
        final AtomicInteger launches=new AtomicInteger();
        @Override public void inspectAndMark(Path file) {}
        @Override public void launch(Path file,String hash,long pid,Path data) throws IOException {
            if (refuse) throw new IOException("Synthetic Windows setup launch failure.");
            launches.incrementAndGet();
        }
    }
    private static final class Fixture implements AutoCloseable {
        final Path directory,staging;
        final StateStore store;
        final UpdateShareFixture.Share http;
        final Path share;
        final PlatformImpl platform=new PlatformImpl();
        final CountDownLatch closed=new CountDownLatch(1);
        final AtomicBoolean consent=new AtomicBoolean(true);
        final Workspace workspace;
        Fixture(Path root,String name) throws Exception {
            directory=Files.createDirectory(root.resolve(name)); staging=Files.createDirectory(directory.resolve("staging"));
            share=Files.createDirectory(directory.resolve("update-share"));
            UpdateShareFixture.publish(share,NEXT,true,"MZ injected test bytes, never executed".getBytes(StandardCharsets.UTF_8),"Synthetic release, not a real host capture.");
            http=new UpdateShareFixture.Share(share);
            store=new StateStore(directory);
            Profile offline=new Profile(UUID.randomUUID(),"Synthetic offline","",23,"","",false,false,
                    "37","Phosphor","None",1,Map.of(),"",null,Profile.Authentication.KERBEROS,"");
            StateStore.State fresh=new StateStore.State(List.of(offline),new Layout.Leaf(UUID.randomUUID(),offline.id()),1000,700);
            var state=new StateStore.State(fresh.profiles(),fresh.layout(),1000,700,AppTheme.Charcoal,fresh.lastProfile(),
                    Map.of(),false,Appearance.defaults(),StateStore.Tutorial.SKIPPED,false,UpdateSettings.defaults());
            store.save(state);
            workspace=edt(() -> {
                Workspace w=new Workspace(store,state,directory.resolve("absent-credential-helper.ps1"),false,
                        new Updates(http,platform,staging),(owner,message) -> consent.get());
                w.onClosed(closed::countDown);
                check(!w.isShowing(),"Fixture window is never shown");
                check(w.commands().stream().map(c -> c.title).collect(java.util.stream.Collectors.toSet())
                        .equals(Shortcuts.commands().stream().map(Shortcuts.Command::title).collect(java.util.stream.Collectors.toSet())),
                        "Actual menu actions and exported shortcut catalog match");
                return w;
            });
        }
        UpdateController controller() throws Exception { return (UpdateController)field(workspace,"updates"); }
        Stage dialog() throws Exception { return (Stage)field(controller(),"dialog"); }
        void manualReady() throws Exception {
            edt(() -> { controller().manual(); return null; });
            await(() -> dialog()!=null && !button(dialog(),"Update...").isDisabled(),"Manual lookup did not finish");
            edt(() -> { check(!dialog().isShowing(),"Updater remains invisible"); return null; });
        }
        void closeDialog() throws Exception {
            edt(() -> {
                Stage d=dialog();
                if (d!=null) {
                    if (d.getOnCloseRequest()!=null) d.getOnCloseRequest().handle(new javafx.stage.WindowEvent(d,javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
                }
                return null;
            });
            await(() -> dialog()==null,"Settings did not close after saving");
        }
        @Override public void close() throws Exception {
            if (closed.getCount()!=0) edt(() -> { workspace.close(false); return null; });
            if (!closed.await(10,TimeUnit.SECONDS)) throw new AssertionError("Workspace persistence did not close");
        }
    }
    private static void profilesAndNotices(Fixture fixture) throws Exception {
        try (DemoHost host=new DemoHost()) {
            edt(() -> {
                Workspace w=fixture.workspace; Profile first=w.profileList().getFirst(),second=first.duplicate(),third=first.duplicate();
                w.putProfile(second); w.putProfile(third);
                ProfilesPage editor=new ProfilesPage(w,second);
                ((TextField)field(editor,"name")).setText("Moved name fixture");
                ListView<?> order=(ListView<?>)field(editor,"list");
                order.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,"","",KeyCode.UP,false,true,false,false));
                check(w.profileList().getFirst().id().equals(second.id()),"Scoped Ctrl+Up handler persists stable-ID ordering");
                editor.editor.moveTo(w.profileList().getFirst(),2,true);
                check(w.profileList().getLast().id().equals(second.id()),"Dropping a dragged profile below the last row moves it there");
                editor.editor.moveTo(w.profileList().getLast(),0,false);
                check(w.profileList().getFirst().id().equals(second.id())
                        && w.profileList().stream().map(Profile::id).distinct().count()==3,"Dropping above the first row moves it back without losing a profile");
                check(((TextField)field(editor,"name")).getText().equals("Moved name fixture")
                        && w.profileList().getFirst().name().equals("Moved name fixture"),"Reordering preserves autosaved fields");
                ListView<?> list=(ListView<?>)field(editor,"list");
                list.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,"","",KeyCode.DOWN,false,true,false,false));
                check(w.profileList().get(1).id().equals(second.id()),"Scoped Ctrl+Down handler moves selected profile");
                FxTestSupport.layout(editor.stage());
                check(list.lookupAll(".fish-profile-delete").stream().anyMatch(n -> !n.isDisabled()),"Each saved profile row carries its own Delete");
                check(FxTestSupport.children(editor.stage()).stream().noneMatch(n -> n instanceof ButtonBase b && b.getAccessibleText()!=null
                        && (b.getAccessibleText().startsWith("Move") || b.getAccessibleText().startsWith("Duplicate"))),
                        "Profiles has no separate move or duplicate buttons");
                editor.dispose();
                FxTestSupport.settle(() -> !editor.editor.saving(),"Profile move did not persist");
                w.commands().stream().filter(c -> c.title.equals("Add pane")).findFirst().orElseThrow().execute();
                w.executeCommand("Add pane");
                w.deleteProfile(first.id());
                check(w.sessionPanes().size()==2,"Deleting current profile keeps both panes");
                for (SessionPane pane:w.sessionPanes()) {
                    check(pane.profile().id().equals(second.id()),"Live/offline profile reference remapped");
                    ComboBox<?> presets=(ComboBox<?>)field(pane,"presets");
                    check(((Profile)presets.getItems().getFirst()).id().equals(second.id()) && presets.getItems().size()==2,
                            "Selectors have persistent order and no deleted profile");
                }
                for (Profile profile:w.profileList()) w.putProfile(new Profile(profile.id(),profile.name(),"127.0.0.1",host.port(),"","",false,false,
                        "37","Phosphor","None",1,Map.of(),""));
                w.selectProfile(w.sessionPanes().get(0),w.profileList().get(0));
                w.selectProfile(w.sessionPanes().get(1),w.profileList().get(1));
                w.activate(w.sessionPanes().getFirst()); w.connectAll(); return null;
            });
            await(() -> fixture.workspace.sessionPanes().stream().allMatch(p -> p.connected() && p.screen().getScreenFields().getSize()>0),
                    "Synthetic loopback sessions did not connect");
            edt(() -> {
                Workspace w=fixture.workspace;
                SessionPane pane=w.active();
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                Session5250 recording=new Session5250("Notice fixture","37",bytes,pane::problem);
                set(pane,"core",recording);
                ByteArrayOutputStream screen=new ByteArrayOutputStream();
                DemoScreens.command(screen,4,0x40,4,0x11,0,8);
                DemoScreens.at(screen,1,1,0x22,"FIXTURE"); DemoScreens.field(screen,2,1,8,0x43,0x24);
                DemoScreens.command(screen,4,0x42,0,0);
                recording.accept(DemoScreens.gds(3,screen.toByteArray()));
                Appearance appearance=w.appearanceSettings();
                w.appearanceSettings(appearance.withLayout(appearance.outline(),
                        new Appearance.PaneInfo(true,false,true,true,true,false,true,true,true)));
                pane.type('X'); bytes.reset(); pane.problem("Numeric input needs Reset.");
                TransientNotice notice=(TransientNotice)field(pane,"noticeOverlay");
                check(pane.recoverableInputError() && notice.isVisible(),"Actual numeric error has bordered notice");
                button(notice,"Dismiss notice").fire();
                check(!notice.isVisible() && pane.recoverableInputError() && bytes.size()==0,"Notice X never resets, unlocks or submits host input");
                check(pane.resetCalloutBox().isVisible() && ((String)field(pane,"notice")).contains("Numeric input"),"Recovery stays available and the status line still says what happened");
                pane.send(KeyMnemonic.RESET);
                check(!pane.recoverableInputError() && bytes.size()==0,"Explicit Reset alone recovers the actual input error");
                SessionPane other=w.sessionPanes().get(1); UUID removed=pane.profile().id();
                w.deleteProfile(removed);
                check(!pane.connected() && other.connected(),"Deleting a connected profile ends only its own socket");
                check(pane.profile().id().equals(other.profile().id()),"Deleted connected profile falls back without dropping panes");
                return null;
            });
        }
    }
    private static boolean says(Stage stage,String text) {
        return FxTestSupport.children(stage).stream().anyMatch(n -> n instanceof Label label && label.getText()!=null && label.getText().contains(text));
    }
    private static String notes(Stage stage) {
        return FxTestSupport.children(stage).stream().filter(MarkdownView.class::isInstance).map(n -> ((MarkdownView)n).plainText()).findFirst().orElse("");
    }
    private static void updateUi(Fixture fixture) throws Exception {
        UpdateController controller=fixture.controller();
        TransientNotice notice=controller.noticeBanner();
        edt(() -> { controller.checkStartup(); return null; });
        await(() -> field(controller,"startupCancel")==null,"Default startup check did not settle");
        edt(() -> { check(!notice.isVisible(),"Startup does not offer a same-line patch by default"); return null; });
        fixture.manualReady();
        edt(() -> {
            Stage dialog=fixture.dialog();
            fixture.workspace.tutorialPreferences().openTopic("Updates","Startup checks");
            CheckBox patch=(CheckBox)button(dialog,"Include patch updates in startup checks");
            check(!patch.isSelected() && !patch.isDisabled(),"Patch notices are opt-in when checking on startup");
            dialog.setWidth(dialog.getMinWidth()); dialog.setHeight(dialog.getMinHeight());
            FxTestSupport.layout(dialog);
            check(patch.getWidth()>patch.getGraphicTextGap() && patch.getWidth()>=patch.prefWidth(-1)-1,
                    "Patch setting fits the minimum dialog");
            FxTestSupport.writeSnapshot(dialog.getScene().getRoot(),1.5,Path.of("build","updates-min-150.png"));
            patch.fire();
            return null;
        });
        await(() -> fixture.workspace.updateSettings().startupPatches(),"Patch preference was not applied");
        fixture.closeDialog();
        edt(() -> { controller.checkStartup(); return null; });
        await(notice::isVisible,"Opted-in startup check did not offer the patch");
        edt(() -> {
            var policy=fixture.workspace.updateSettings();
            fixture.workspace.updateSettings(new UpdateSettings(true,policy.channel(),policy.ignoredVersion(),false));
            check(!notice.isVisible(),"Turning off the option dismisses an already offered patch");
            fixture.workspace.updateSettings(policy);
            return null;
        });
        edt(() -> { invoke(fixture.controller(),"checkStartup"); return null; });
        await(() -> ((TransientNotice)field(fixture.controller(),"notice")).isVisible(),"Startup notice missing");
        edt(() -> {
            button((Parent)field(fixture.controller(),"notice"),"Hide version").fire();
            check(fixture.workspace.updateSettings().ignoredVersion().equals(NEXT),"Hide records the exact offered version");
            invoke(fixture.controller(),"checkStartup"); return null;
        });
        Thread.sleep(100);
        edt(() -> { check(!((TransientNotice)field(fixture.controller(),"notice")).isVisible(),"Exact ignored startup version stays hidden"); return null; });
        fixture.manualReady();
        fixture.consent.set(false);
        edt(() -> { button(fixture.dialog(),"Update...").fire(); return null; });
        check(fixture.http.copies.get()==0 && fixture.platform.launches.get()==0,"Declined consent downloads and launches nothing");
        fixture.http.fail=true;
        edt(() -> { button(fixture.dialog(),"Check for updates").fire(); return null; });
        await(() -> !button(fixture.dialog(),"Check for updates").isDisabled() && button(fixture.dialog(),"Update...").isDisabled(),"Manual error/retry did not settle");
        edt(() -> {
            Stage dialog=fixture.dialog();
            check(says(dialog,"The update folder cannot be reached.") && !says(dialog,"up to date") && !button(dialog,"Update...").isVisible(),
                    "A folder that cannot be reached is said to be unreachable, never 'up to date'");
            String detail=notes(dialog);
            check(detail.contains(fixture.share.toString()) && detail.contains("did not look on GitHub") && detail.contains("Synthetic network refusal"),
                    "The detail names the folder as written, that GitHub was not consulted and what was reported: "+detail);
            return null;
        });
        fixture.http.fail=false;
        // A release that is still being copied is neither offered nor mistaken for "up to date".
        Path manifest=fixture.share.resolve(NEXT).resolve(Updates.MANIFEST),aside=fixture.share.resolve("release.json.aside");
        Files.move(manifest,aside);
        edt(() -> { button(fixture.dialog(),"Check for updates").fire(); return null; });
        await(() -> edt(() -> says(fixture.dialog(),"Fish "+NEXT+" is not completely published yet.")),"An unfinished release is not reported as such");
        edt(() -> {
            check(!says(fixture.dialog(),"up to date") && !button(fixture.dialog(),"Update...").isVisible() && !button(fixture.dialog(),"Check for updates").isDisabled(),
                    "An unfinished release offers nothing and can be checked again");
            return null;
        });
        Files.writeString(manifest,"{ \"format\": 1, \"product\": \"Fish\", \"installer\": \"https://evil.invalid/setup.exe\" }");
        edt(() -> { button(fixture.dialog(),"Check for updates").fire(); return null; });
        await(() -> edt(() -> says(fixture.dialog(),"Fish "+NEXT+" in the update folder cannot be used.")),"A damaged release is not reported as such");
        edt(() -> { check(!says(fixture.dialog(),"up to date") && !button(fixture.dialog(),"Update...").isVisible(),"A damaged release offers nothing"); return null; });
        check(fixture.http.copies.get()==0 && fixture.platform.launches.get()==0,"None of those copied or ran anything");
        Files.delete(manifest); Files.move(aside,manifest);
        edt(() -> { button(fixture.dialog(),"Check for updates").fire(); return null; });
        await(() -> !button(fixture.dialog(),"Update...").isDisabled(),"Manual retry failed");
        fixture.consent.set(true); fixture.http.block=true;
        edt(() -> { button(fixture.dialog(),"Update...").fire(); return null; });
        await(() -> fixture.http.copies.get()>0,"Injected download did not start");
        fixture.closeDialog();
        await(() -> { try (var files=Files.list(fixture.staging)) { return files.findAny().isEmpty(); } },"Cancel leaked staging");
        check(fixture.platform.launches.get()==0 && !fixture.workspace.closing(),"Cancel preserves the running app and executes nothing");
        fixture.http.block=false; fixture.platform.refuse=true;
        fixture.manualReady();
        edt(() -> { button(fixture.dialog(),"Update...").fire(); return null; });
        await(() -> !button(fixture.dialog(),"Check for updates").isDisabled() && !fixture.workspace.closing(),"Launch failure did not restore retry");
        check(fixture.platform.launches.get()==0,"Launch failure is not reported successful");
        fixture.closeDialog();
        fixture.platform.refuse=false;
        fixture.manualReady();
        edt(() -> { button(fixture.dialog(),"Update...").fire(); return null; });
        check(fixture.closed.await(10,TimeUnit.SECONDS),"Verified handoff did not save/close cleanly");
        check(fixture.platform.launches.get()==1,"Exactly one injected installer handoff, never a real process");
        try (StateStore reopened=new StateStore(fixture.directory)) {
            check(reopened.load().updates().ignoredVersion().equals(NEXT),"Handoff saves update choices before closing");
            check(reopened.load().updates().startupPatches(),"Opt-in persists alongside the hidden version");
        }
    }
    private static void reset(Fixture fixture) throws Exception {
        edt(() -> {
            Method method=Workspace.class.getDeclaredMethod("maintenance",Workspace.Maintenance.class,Consumer.class);
            method.setAccessible(true);
            boolean started=(boolean)method.invoke(fixture.workspace,(Workspace.Maintenance)fixture.store::factoryReset,
                    (Consumer<String>)message -> { throw new AssertionError(message); });
            check(started,"Factory reset uses production maintenance lifecycle"); return null;
        });
        check(fixture.closed.await(10,TimeUnit.SECONDS),"Factory reset did not close");
        try (StateStore reopened=new StateStore(fixture.directory)) {
            var state=reopened.load();
            check(state.tutorial()==StateStore.Tutorial.NEW && state.connectOnStartup()
                    && state.profiles().getFirst().authentication()==Profile.Authentication.KERBEROS,"Factory startup follows the new explicit connection default");
        }
    }
    public static void main(String[] args) throws Exception {
        Ui.install();
        Path root=Files.createTempDirectory("Fish-maintenance-ui-fixtures-");
        try {
            boolean updatesOnly=List.of(args).contains("--updates-only");
            if (!updatesOnly) try (Fixture fixture=new Fixture(root,"profiles")) { profilesAndNotices(fixture); }
            try (Fixture fixture=new Fixture(root,"updates")) { updateUi(fixture); }
            if (!updatesOnly) try (Fixture fixture=new Fixture(root,"reset")) { reset(fixture); }
            edt(() -> { for (Window window:Window.getWindows()) check(!window.isShowing(),"No fixture ever opens a desktop window"); return null; });
        } catch (Throwable t) {
            t.printStackTrace();
            if (!Boolean.getBoolean("fish.embeddedJvm")) System.exit(1);
            throw t;
        } finally {
            FxTestSupport.closeAllWindows();
            FxTestSupport.deleteTree(root);
        }
        System.out.println("Never-shown production profile/update/reset/notice UI checks passed: "+checks);
        Ui.finishTestRun();
    }
}
