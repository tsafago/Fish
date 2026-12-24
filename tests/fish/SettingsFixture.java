package fish.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import fish.demo.DemoHost;
import fish.model.*;
import fish.update.Updates;

/**
 * An isolated Fish window on a local demo host that is never shown, for the harnesses that picture, audit or
 * time Settings. Its state lives in a scratch folder under build\ and is removed on close; update checks
 * answer "nothing new" from an empty stand-in for an update folder.
 */
final class SettingsFixture implements AutoCloseable {
    final Path root;
    final ShortcutFixture links;
    final DemoHost host=new DemoHost();
    final StateStore store;
    final ApplicationWindows app;
    final Workspace window;
    final Profile first;
    private final java.util.concurrent.CountDownLatch closed=new java.util.concurrent.CountDownLatch(1);

    /**
     * Opens one pane for each device (DEMOA1 is the menu, DEMOA2 the list with two rows of function keys, DEMOA3
     * order entry). Two panes sit side by side; a third goes under the second.
     */
    SettingsFixture(String name,AppTheme theme,String... devices) throws Exception {
        Ui.install();
        root=Files.createTempDirectory(Path.of("build"),name+"-");
        // Desktop and Startup shortcuts are read from and written to this folder, never the real ones.
        links=new ShortcutFixture(root);
        store=new StateStore(root);
        String[] names={"Production","Customers","Orders"};
        List<Profile> profiles=new java.util.ArrayList<>();
        List<Layout> leaves=new java.util.ArrayList<>();
        for (int i=0;i<devices.length;i++) {
            Profile profile=new Profile(UUID.randomUUID(),names[i],"127.0.0.1",host.port(),devices[i],"",false,false,"37","Phosphor","None",1,Map.of(),"");
            profiles.add(profile);
            leaves.add(new Layout.Leaf(UUID.randomUUID(),profile.id()));
        }
        first=profiles.getFirst();
        Layout layout=switch (devices.length) {
            case 1 -> leaves.get(0);
            case 2 -> new Layout.Split(true,.5,leaves.get(0),leaves.get(1));
            case 3 -> new Layout.Split(true,.5,leaves.get(0),new Layout.Split(false,.5,leaves.get(1),leaves.get(2)));
            default -> throw new IllegalArgumentException("One to three panes");
        };
        StateStore.State state=new StateStore.State(profiles,layout,devices.length>1 ? 1500 : 1120,devices.length>1 ? 900 : 760,
                theme,first.id(),Map.of(),true,Appearance.defaults(),StateStore.Tutorial.SKIPPED,false,
                new UpdateSettings(false,UpdateSettings.Channel.PREVIEW_PATCHES,""));
        store.save(state);
        app=FxTestSupport.fx(() -> {
            ApplicationWindows result=new ApplicationWindows(store,root.resolve("absent-credentials.ps1"),false,false,
                    (s,initial,helper,demo) -> new Workspace(s,initial,helper,demo,new Updates(
                            fish.update.UpdateShareFixture.empty(),
                            new Updates.Platform() {
                                @Override public void inspectAndMark(Path path) { throw new AssertionError("No installer"); }
                                @Override public void launch(Path path,String hash,long pid,Path data) { throw new AssertionError("No installer"); }
                            }),(owner,message) -> false,false),store::save);
            result.onClosed(closed::countDown);
            result.restore(state);
            FxTestSupport.layout(result.windows().getFirst());
            return result;
        });
        window=FxTestSupport.fx(() -> app.windows().getFirst());
    }

    /** Adds a password profile and a Kerberos profile, so the Profiles page has both kinds to show. */
    void addSampleProfiles() throws Exception {
        FxTestSupport.fx(() -> {
            window.putProfile(new Profile(UUID.randomUUID(),"Development","dev.example.com",23,"DEVDSP01","QPGMR",true,true,"37","Ice","None",1,Map.of(),""));
            window.putProfile(Profile.createKerberos("Reporting"));
            return null;
        });
    }

    void settle(String what) throws Exception { FxTestSupport.await(() -> !app.saving(),what); }

    @Override public void close() throws Exception {
        try {
            FxTestSupport.fx(() -> {
                Preferences open=window.tutorialPreferences();
                if (open!=null) { open.profiles.discard(); open.forceDispose(); }
                app.quit();
                return null;
            });
            // The last save is still being written when quit returns; the folder is not removed under it.
            closed.await(5,java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            FxTestSupport.closeAllWindows();
            host.close();
            links.close();
            try { FxTestSupport.deleteTree(root); } catch (java.io.IOException ignored) {}
        }
    }
}
