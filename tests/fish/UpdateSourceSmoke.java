package fish.ui;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import fish.Main;
import fish.model.AppTheme;
import fish.model.Appearance;
import fish.model.ConfigSchema;
import fish.model.Layout;
import fish.model.Profile;
import fish.model.StateStore;
import fish.model.UpdateSettings;
import fish.security.KioskMode;
import fish.update.GitHubUpdatesSmoke;
import fish.update.UpdateShareFixture;
import fish.update.Updates;
import static fish.ui.FxTestSupport.*;

/**
 * Where updates come from, as a person meets it in Settings > Updates: GitHub unless told otherwise; a click on
 * Check for updates only checks; holding it for three seconds opens the choice of source; a folder is accepted only
 * once it has been read, is saved, is then the only place looked in, and can be given up for GitHub again. GitHub
 * is answered from memory and the folders are scratch ones. With -Dfish.test.evidence=folder it writes pictures.
 */
public final class UpdateSourceSmoke {
    private static int checks;
    private static Path evidence;
    private static final String ONLINE="9.0.0",LOCAL="8.0.0";

    private static void check(boolean passed,String detail) {
        if (!passed) throw new AssertionError(detail);
        checks++;
    }

    /** GitHub, from memory: one stable release far above this build. Counts what was asked of it. */
    private static final class GitHub implements Updates.Transport {
        final List<URI> asked=new ArrayList<>();
        private final byte[] feed=ConfigSchema.json(List.of(GitHubUpdatesSmoke.release(ONLINE,false))).getBytes(StandardCharsets.UTF_8);
        @Override public synchronized void fetch(URI url,OutputStream target,long limit,Updates.Cancel cancel,LongConsumer progress) throws IOException {
            cancel.check();
            asked.add(url);
            if (!url.equals(Updates.API)) throw new IOException("No synthetic response for "+url);
            target.write(feed);
        }
        synchronized int requests() { return asked.size(); }
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type,boolean down) {
        return new MouseEvent(type,8,8,8,8,MouseButton.PRIMARY,1,false,false,false,false,down,false,false,false,false,true,null);
    }
    private static void press(Node node) { fxRun(() -> Event.fireEvent(node,mouse(MouseEvent.MOUSE_PRESSED,true))); }
    private static void release(Node node) { fxRun(() -> Event.fireEvent(node,mouse(MouseEvent.MOUSE_RELEASED,false))); }
    private static void leave(Node node) { fxRun(() -> Event.fireEvent(node,mouse(MouseEvent.MOUSE_EXITED,true))); }

    private static boolean says(Stage window,String text) {
        return children(window).stream().anyMatch(node -> node instanceof Label label && label.isVisible() && label.getText()!=null && label.getText().contains(text));
    }

    private static String detail(Stage window) {
        return children(window).stream().filter(MarkdownView.class::isInstance).map(node -> ((MarkdownView)node).plainText()).findFirst().orElse("");
    }

    private static void picture(Stage window,String name) throws Exception {
        if (evidence==null) return;
        fx(() -> {
            // An unshown scene never repaints a ScrollPane's cached viewport bitmap.
            for (Node viewport:window.getScene().getRoot().lookupAll(".viewport")) viewport.setCache(false);
            layout(window);
            writeSnapshot(window.getScene().getRoot(),1.0,evidence.resolve(name+".png"));
            return null;
        });
        System.out.println("wrote "+name+".png");
    }

    private static void run(Path root,AppTheme theme) throws Exception {
        String slug=theme.name().toLowerCase(java.util.Locale.ROOT);
        Path directory=Files.createDirectory(root.resolve("workspace-"+slug));
        Path folder=Files.createDirectory(root.resolve("Fish updates "+slug));
        UpdateShareFixture.publish(folder,LOCAL,false,UpdateShareFixture.EXE,"Synthetic release in a scratch update folder.");
        GitHub github=new GitHub();
        CountDownLatch closed=new CountDownLatch(1);
        {
            // The workspace takes the store over and closes it.
            StateStore store=new StateStore(directory);
            Profile offline=new Profile(UUID.randomUUID(),"Synthetic offline","",23,"","",false,false,
                    "37","Phosphor","None",1,Map.of(),"",null,Profile.Authentication.KERBEROS,"");
            StateStore.State state=new StateStore.State(List.of(offline),new Layout.Leaf(UUID.randomUUID(),offline.id()),1000,700,theme,offline.id(),
                    Map.of(),false,Appearance.defaults(),StateStore.Tutorial.SKIPPED,false,new UpdateSettings(false,UpdateSettings.Channel.STABLE,""));
            store.save(state);
            check(state.updates().folder().isEmpty() && !StateStore.properties(state).containsKey("updates.folder"),
                    "A workspace starts on GitHub and writes no update folder");
            Workspace w=fx(() -> {
                Workspace workspace=new Workspace(store,state,directory.resolve("absent-credential-helper.ps1"),false,
                        new Updates(github,new Updates.Platform() {
                            @Override public void inspectAndMark(Path path) { throw new AssertionError("Nothing is installed here"); }
                            @Override public void launch(Path path,String hash,long pid,Path data) { throw new AssertionError("Nothing is installed here"); }
                        },Files.createDirectory(directory.resolve("staging")),java.time.Duration.ofSeconds(5)),(owner,message) -> false);
                workspace.onClosed(closed::countDown);
                return workspace;
            });
            try {
                UpdateController controller=(UpdateController)field(w,"updates");
                fxRun(() -> w.preferences("Check for updates"));
                Preferences settings=fx(w::tutorialPreferences);
                Stage window=fx(settings::dialog);
                fxRun(() -> layout(window));
                Button checkButton=(Button)button(window,"Check for updates");
                // The Updates page looks once when it opens, as it always has.
                await(() -> says(window,"Fish "+ONLINE+" is available.") && !checkButton.isDisabled(),"Opening the Updates page did not check GitHub");
                check(github.requests()==1 && fx(settings::updateSourceDialog)==null,"Opening Settings shows no source window");
                check(!says(window,"Updates come only from"),"On GitHub the page says nothing about a folder");

                // --- a click is a check, and only a check ---
                press(checkButton); release(checkButton);
                await(() -> github.requests()==2 && says(window,"Fish "+ONLINE+" is available.") && !checkButton.isDisabled(),"A click did not check GitHub");
                check(fx(settings::updateSourceDialog)==null,"A click checks once and opens nothing");

                // --- a press that leaves the button, or ends early, is not a hold ---
                press(checkButton);
                Thread.sleep(1000);
                leave(checkButton);
                Thread.sleep(2600);
                release(checkButton);
                check(fx(settings::updateSourceDialog)==null && github.requests()==2,"Moving off the button ends the wait, and letting go outside it does nothing");
                press(checkButton);
                Thread.sleep(1500);
                release(checkButton);
                await(() -> github.requests()==3 && !checkButton.isDisabled(),"A press shorter than the hold is still a click");
                Thread.sleep(2000);
                check(fx(settings::updateSourceDialog)==null,"and it never opens the source window afterwards");

                // --- three seconds open the choice; letting go then is not a click ---
                press(checkButton);
                Thread.sleep(2500);
                check(fx(settings::updateSourceDialog)==null,"Nothing opens before three seconds");
                await(() -> settings.updateSourceDialog()!=null,3,"Holding Check for updates did not open the update source window");
                release(checkButton);
                Thread.sleep(400);
                check(github.requests()==3 && !checkButton.isDisabled(),"Letting go after a hold does not also check for updates");
                UpdateSourceDialog first=fx(settings::updateSourceDialog);
                fx(() -> {
                    check(first.source.getValue().equals(UpdateSourceDialog.GITHUB) && first.source.getItems().equals(List.of("GitHub releases","A folder")),
                            "The window starts on GitHub releases, with a folder as the other choice");
                    check(first.folder.isDisabled() && first.browse.isDisabled() && first.save.isDefaultButton() && !first.stage.isShowing(),
                            "No folder can be typed until a folder is chosen; the fixture shows no window");
                    return null;
                });
                picture(first.stage,"update-source-github-"+slug);

                // --- cancel changes nothing ---
                fxRun(() -> { first.source.setValue(UpdateSourceDialog.FOLDER); first.folder.setText(folder.toString()); first.cancel.fire(); });
                Thread.sleep(300);
                check(fx(() -> w.updateSettings().folder()).isEmpty() && !fx(first::looking),"Cancel leaves updates on GitHub");

                // --- a folder must be a full path, and must be readable, before it is accepted ---
                press(checkButton);
                await(() -> settings.updateSourceDialog()!=first,5,"A second hold did not open the window again");
                release(checkButton);
                UpdateSourceDialog second=fx(settings::updateSourceDialog);
                fxRun(() -> { second.source.setValue(UpdateSourceDialog.FOLDER); second.folder.setText("updates"); second.save.fire(); });
                check(fx(() -> second.status.getText()).startsWith("Enter the full path of a folder") && !fx(second::looking)
                        && fx(() -> w.updateSettings().folder()).isEmpty(),"A name that is not a full path is refused at once");
                for (String address:List.of("https://example.invalid/updates","\\\\server-only","..\\updates")) {
                    fxRun(() -> { second.folder.setText(address); second.save.fire(); });
                    check(fx(() -> second.status.getText()).startsWith("Enter the full path of a folder") && !fx(second::looking),"Not a folder: "+address);
                }
                Path missing=root.resolve("no such folder "+slug);
                fxRun(() -> { second.folder.setText(missing.toString()); second.save.fire(); });
                await(() -> second.status.getText().startsWith("The update folder was not found."),"A folder that is not there was not reported");
                check(fx(() -> second.status.getText()).endsWith("The update source was not changed.") && fx(() -> w.updateSettings().folder()).isEmpty()
                        && !fx(() -> second.save.isDisabled()),"A folder Fish cannot read is not accepted, and the window stays open to try again");
                picture(second.stage,"update-source-folder-not-found-"+slug);
                fxRun(() -> second.folder.setText("\""+folder+"\""));
                picture(second.stage,"update-source-folder-"+slug);
                fxRun(() -> second.save.fire());
                await(() -> w.updateSettings().folder().equals(folder.toString()),"A readable folder was not accepted");
                await(() -> !settings.saving() && folder.toString().equals(StateStore.readProperties(store.file()).getProperty("updates.folder")),
                        "The update folder was not saved to the workspace file");
                check(github.requests()==3,"Choosing a folder asks nothing of GitHub");
                fx(() -> {
                    check(says(window,"Updates come only from the folder "+folder+", not from GitHub."),"With a folder set the page says so");
                    check(!says(window,"Fish "+ONLINE+" is available.") && says(window,"Fish "+Main.VERSION)
                            && button(window,"Update...").isDisabled(),"What GitHub offered is no longer offered");
                    return null;
                });

                // --- the folder is now the only place looked in ---
                press(checkButton); release(checkButton);
                await(() -> says(window,"Fish "+LOCAL+" is available."),"A check did not read the update folder");
                check(github.requests()==3 && !says(window,"Fish "+ONLINE),"The folder's release is offered and GitHub, which has a newer one, is not asked");
                picture(window,"settings-updates-from-a-folder-"+slug);
                Path aside=root.resolve("moved away "+slug);
                Files.move(folder,aside);
                press(checkButton); release(checkButton);
                await(() -> says(window,"The update folder was not found."),"A folder that has gone was not reported");
                fx(() -> {
                    check(!says(window,"up to date") && !says(window,"is available") && !button(window,"Update...").isVisible(),
                            "A folder that cannot be read is not 'up to date' and offers nothing");
                    String detail=detail(window);
                    check(detail.contains(folder.toString()) && detail.contains("did not look on GitHub") && !detail.contains("Synthetic release"),
                            "The detail names the folder and says GitHub was not consulted: "+detail);
                    return null;
                });
                check(github.requests()==3 && fx(() -> w.updateSettings().folder()).equals(folder.toString()),
                        "Fish does not fall back to GitHub, and the folder stays chosen");
                picture(window,"settings-updates-folder-not-found-"+slug);
                Files.move(aside,folder);

                UpdateSourceDialog before=fx(settings::updateSourceDialog);

                // --- back to GitHub ---
                press(checkButton);
                await(() -> settings.updateSourceDialog()!=before,5,"A hold did not open the window to go back");
                release(checkButton);
                UpdateSourceDialog back=fx(settings::updateSourceDialog);
                fx(() -> {
                    check(back.source.getValue().equals(UpdateSourceDialog.FOLDER) && back.folder.getText().equals(folder.toString()) && !back.folder.isDisabled(),
                            "The window shows the folder in use");
                    back.source.setValue(UpdateSourceDialog.GITHUB);
                    check(back.folder.isDisabled(),"Choosing GitHub sets the folder aside");
                    back.save.fire();
                    return null;
                });
                await(() -> w.updateSettings().folder().isEmpty(),"GitHub was not restored");
                await(() -> !settings.saving() && !StateStore.readProperties(store.file()).containsKey("updates.folder"),"The update folder was not removed from the workspace file");
                check(!says(window,"Updates come only from"),"Back on GitHub the page no longer mentions a folder");
                press(checkButton); release(checkButton);
                await(() -> says(window,"Fish "+ONLINE+" is available."),"A check after restoring did not go to GitHub");
                check(fx(() -> w.updateSettings().channel())==UpdateSettings.Channel.STABLE && !fx(() -> w.updateSettings().startup()),
                        "Other update settings were kept through both changes");

                // --- kiosk mode has no source window ---
                KioskMode.setTestOverride(true);
                try {
                    press(checkButton);
                    Thread.sleep(3400);
                    release(checkButton);
                    fxRun(() -> { try { invoke(settings,"chooseUpdateSource"); } catch (Exception e) { throw new AssertionError(e); } });
                    check(fx(settings::updateSourceDialog)==back,"Kiosk mode opens no update source window, by the button or otherwise");
                } finally { KioskMode.setTestOverride(null); }

                // --- at startup too, with Settings closed ---
                int asked=github.requests();
                fxRun(settings::forceDispose);
                fxRun(() -> w.updateSettings(new UpdateSettings(true,UpdateSettings.Channel.STABLE,"",true,folder.toString())));
                fxRun(controller::checkStartup);
                await(() -> field(controller,"startupOffer")!=null,"The startup check did not look in the update folder");
                check(((Updates.Release)field(controller,"startupOffer")).version().toString().equals(LOCAL) && github.requests()==asked,
                        "The startup check offers the folder's release and asks nothing of GitHub");
                fxRun(() -> w.updateSettings(w.updateSettings().from("")));
                check(fx(() -> field(controller,"startupOffer"))==null,"Going back to GitHub withdraws the folder's startup offer");
            } finally {
                fxRun(() -> {
                    Preferences open=w.tutorialPreferences();
                    if (open!=null) open.forceDispose();
                    w.close(true);
                });
                check(closed.await(10,TimeUnit.SECONDS),"The fixture workspace did not close");
            }
        }
        // --- the file ---
        try (StateStore store=new StateStore(directory)) {
            StateStore.State saved=store.load();
            Properties withFolder=StateStore.properties(saved);
            withFolder.setProperty("updates.folder","\\\\server\\share\\Fish updates");
            check(store.decode(withFolder).updates().folder().equals("\\\\server\\share\\Fish updates")
                    && "\\\\server\\share\\Fish updates".equals(StateStore.properties(store.decode(withFolder)).getProperty("updates.folder")),
                    "A deployed update folder is read and written back unchanged");
            withFolder.setProperty("updates.folder","");
            check(store.decode(withFolder).updates().folder().isEmpty() && !StateStore.properties(store.decode(withFolder)).containsKey("updates.folder"),
                    "An empty entry is GitHub, and is not written back");
            withFolder.setProperty("updates.folder","two\nlines");
            boolean refused=false;
            try { store.decode(withFolder); } catch (IOException | IllegalArgumentException expected) { refused=true; }
            check(refused,"An entry that is not one line is not accepted as a folder");
            check(ConfigSchema.document().contains("updates.folder"),"The settings catalog documents the update folder");
        }
    }

    public static void main(String[] args) throws Exception {
        String wanted=System.getProperty("fish.test.evidence","");
        if (!wanted.isBlank()) { evidence=Path.of(wanted).toAbsolutePath(); Files.createDirectories(evidence); }
        Ui.install();
        Path root=Files.createTempDirectory(Path.of("build"),"update-source-").toAbsolutePath();
        try {
            run(root,AppTheme.Charcoal);
            if (evidence!=null) run(root,AppTheme.Paper);
            System.out.println("UpdateSourceSmoke: click, press and hold, the choice of source, both sources and the settings file verified: "+checks+" checks");
        } finally {
            Ui.shutdown();
            try { deleteTree(root); } catch (IOException ignored) {}
        }
        System.exit(0);
    }
}
