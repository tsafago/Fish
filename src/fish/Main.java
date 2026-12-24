package fish;

import java.nio.file.*;
import java.util.*;
import fish.demo.DemoHost;
import fish.model.*;
import fish.security.KioskMode;
import fish.ui.*;

public final class Main {
    public static final String NOTICE_DIAGNOSTICS_PROPERTY="fish.diagnoseStartupNotice";
    public static final String VERSION = "0.11.0";
    private Main() {}
    public static void main(String[] args) {
        System.setProperty("javafx.enablePreview", "true");
        System.setProperty("javafx.suppressPreviewWarning", "true");
        if (args.length==1 && args[0].equals("--aot-warmup")) {
            runAotWarmup();
            return;
        }
        if (args.length==1 && args[0].equals("--admin-verify")) {
            System.exit(KioskMode.isUserAdmin() ? 0 : 1);
            return;
        }
        if (args.length==2 && args[0].equals("--admin-kiosk")
                && (args[1].equalsIgnoreCase("enable") || args[1].equalsIgnoreCase("disable"))) {
            try {
                KioskMode.writeDirect(args[1].equalsIgnoreCase("enable"));
                System.exit(0);
            } catch (java.io.IOException e) {
                System.err.println("Fish could not update HKLM\\SOFTWARE\\Fish\\KioskMode: "+e.getMessage());
                System.exit(1);
            }
            return;
        }
        if (args.length==1 && args[0].equals("--uninstall-cleanup")) {
            // Older cached MSIs can still invoke this switch. Never start the UI or purge user data.
            return;
        }
        if (args.length>0 && args[0].equals("--config")) {
            System.exit(Configuration.run(Arrays.copyOfRange(args,1,args.length),System.out,System.err));
            return;
        }
        boolean demonstration = false;
        Path supplied = null;
        UUID requestedLayout=null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--demo")) demonstration = true;
            else if (args[i].equals("--diagnose-startup-notice")) System.setProperty(NOTICE_DIAGNOSTICS_PROPERTY,"true");
            else if (args[i].equals("--data-dir") && i + 1 < args.length) supplied = Path.of(args[++i]);
            else if (args[i].equals("--layout") && i+1<args.length) {
                if (requestedLayout!=null) { System.err.println("Supply --layout only once."); System.exit(2); return; }
                try { requestedLayout=SavedLayout.reference(args[++i]); }
                catch (IllegalArgumentException e) { System.err.println(e.getMessage()); System.exit(2); return; }
            }
            else if (args[i].equals("--help")) {
                System.out.println("Fish [--demo] [--data-dir DIRECTORY] [--layout UUID] [--diagnose-startup-notice]\n"
                        + "--layout opens exactly one new auto-connecting window from a named saved layout.\n"
                        + "--demo starts a loopback-only synthetic TN5250 host in a separate temporary workspace.\n"
                        + "--diagnose-startup-notice adds a shareable, text-free diagnostic to the Help menu.\n"
                        + "Fish --config <command> ... provides offline configuration.\n"+Configuration.HELP);
                return;
            } else {
                System.err.println("Unknown or incomplete argument: " + args[i]);
                System.exit(2);
            }
        }
        if (isKioskLaunchBlocked(demonstration,requestedLayout)) {
            if (!WorkspaceRecovery.showKioskBlockedAndAllowUnlock()) {
                System.exit(0);
                return;
            }
        }
        launchWithRecovery(demonstration,supplied,requestedLayout,args.length==0,true);
    }

    public static boolean isKioskLaunchBlocked(boolean demonstration,UUID requestedLayout) {
        return KioskMode.isEnabled() && (demonstration || requestedLayout==null);
    }

    private static void launchWithRecovery(boolean demonstration,Path supplied,UUID requestedLayout,boolean defaultShortcut,boolean allowFactoryReset) {
        Path fallbackDir=supplied!=null ? supplied
                : defaultDirectory(Path.of(Optional.ofNullable(System.getenv("APPDATA")).orElse(System.getProperty("user.home"))));
        LaunchBroker.Claim openedClaim=null;
        DemoHost openedHost=null;
        try {
            if (demonstration && requestedLayout!=null) throw new IllegalArgumentException("--layout cannot be combined with --demo.");
            Path directory = supplied != null ? supplied : demonstration ? Files.createTempDirectory("Fish-demo-") : fallbackDir;
            java.util.concurrent.atomic.AtomicReference<ApplicationWindows> running=new java.util.concurrent.atomic.AtomicReference<>();
            LaunchBroker.Claim claim=LaunchBroker.claim(directory,VERSION+(demonstration ? ":demo" : ":normal"),requestedLayout,defaultShortcut,(id,ordinary) -> {
                var accepted=new java.util.concurrent.atomic.AtomicInteger();
                try {
                    Ui.runAndWait(() -> {
                        ApplicationWindows app=running.get();
                        if (app!=null) accepted.set(app.openRequest(id,ordinary));
                    });
                } catch (RuntimeException e) {
                    System.getLogger(Main.class.getName()).log(System.Logger.Level.ERROR,"New Fish window failed",e);
                }
                return accepted.get();
            });
            if (claim.forwarded()) return;
            openedClaim=claim;
            // A demonstration in a folder of its own leaves nothing behind, so it keeps no log either.
            if (supplied!=null || !demonstration)
                Log.start(directory,(demonstration ? "demonstration" : "normal")+(requestedLayout!=null ? ", saved layout "+requestedLayout : "")
                        +(KioskMode.isEnabled() ? ", kiosk mode" : ""));
            Ui.FxBoot.startAsync();
            java.util.concurrent.CompletableFuture<Void> awtWarmup=java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    java.awt.Color unused=Ui.BACKGROUND;
                    if (unused!=null) TerminalFonts.resolve(Appearance.defaults().font());
                } catch (Throwable ignored) {}
            });
            StateStore store=claim.store();
            DemoHost host = demonstration ? DemoHost.interactive() : null;
            openedHost=host;
            StateStore.State savedDemo=demonstration && supplied!=null && Files.isRegularFile(store.file()) ? store.load() : null;
            StateStore.State state=demonstration
                    ? demoState(Objects.requireNonNull(host).port()).withTerminalInput(
                            savedDemo==null || savedDemo.clickableFunctionKeys(),savedDemo!=null && savedDemo.acsStylePaste(),
                            savedDemo==null || savedDemo.keyboardBuffering(),savedDemo!=null && savedDemo.doubleClickEnter())
                            .withClickableLinks(savedDemo==null || savedDemo.clickableLinks())
                    : WorkspaceRecovery.load(store);
            if (state==null) {
                Log.info(Main.class,"Workspace was not opened; Fish is closing");
                claim.broker().close(); store.close(); if (host!=null) host.close(); System.exit(0); return;
            }
            Log.info(Main.class,"Workspace open: "+state.profiles().size()+" profiles, "+state.layout().leaves().size()+" panes, "
                    +state.savedLayouts().size()+" saved layouts, theme "+state.appTheme()+", connect on startup "+state.connectOnStartup()
                    +(store.repairs().isEmpty() ? "" : ", "+store.repairs().size()+" repairs"));
            UUID launchLayout=defaultShortcut && !KioskMode.isEnabled()
                    ? LayoutShortcuts.defaultStartupLayout(state,directory) : requestedLayout;
            StartupBanner.openOnce(state.appTheme(),state.appearance().custom().orElse(null));
            java.util.concurrent.CompletableFuture<Void> fontWarmup=awtWarmup.thenRunAsync(() -> {
                try {
                    java.awt.Font resolved=TerminalFonts.resolve(state.appearance().font());
                    TerminalFonts.validate(resolved,state.profiles());
                } catch (Exception ignored) {}
            });
            // Settings lists every fixed-width font on the computer. Finding them takes a moment, so it is done ahead of time.
            fontWarmup.thenRunAsync(() -> {
                try { TerminalFonts.installed(); } catch (Throwable ignored) {}
            });
            Ui.install(state.appTheme(),state.appearance().custom().orElse(null));
            if (demonstration || state.connectOnStartup() || requestedLayout!=null) {
                try { fontWarmup.get(2,java.util.concurrent.TimeUnit.SECONDS); }
                catch (Exception ignored) {}
            }
            Path location = NativeLibrary.codeLocation(Main.class);
            Path appFolder = Files.isDirectory(location) ? location : location.getParent();
            Path helper = (appFolder != null && Files.isRegularFile(appFolder.resolve("credential-store.ps1"))
                    ? appFolder.resolve("credential-store.ps1")
                    : Path.of("scripts", "credential-store.ps1")).toAbsolutePath().normalize();
            boolean demo = demonstration;
            boolean temporary = supplied == null && demonstration;
            Ui.runLater(() -> {
                try {
                    ApplicationWindows application=new ApplicationWindows(store,helper,demo);
                    application.onClosed(() -> {
                        running.set(null);
                        Log.info(Main.class,"Fish "+VERSION+" closed");
                        try { claim.broker().close(); }
                        catch (java.io.IOException e) { Log.warn(Main.class,"Could not remove Fish launch metadata: "+e.getMessage()); }
                        if (host != null) host.close();
                        if (temporary) {
                            try {
                                Files.deleteIfExists(directory.resolve("workspace.xml"));
                                Files.deleteIfExists(directory.resolve("workspace.xml.tmp"));
                                Files.deleteIfExists(directory.resolve("workspace.lock"));
                                Files.delete(directory);
                            } catch (java.io.IOException e) {
                                Log.warn(Main.class,"Could not remove temporary demo workspace: "+e.getMessage());
                            }
                        }
                        javafx.application.Platform.exit();
                    });
                    Workspace.withDeferredFontWarmup(fontWarmup,() -> application.restore(state,launchLayout,requestedLayout!=null));
                    if (!store.repairs().isEmpty() && !application.windows().isEmpty())
                        application.windows().getFirst().settingsRepaired(store.repairs(),store.repairBackup());
                    running.set(application);
                    if (!store.loadNotice().isEmpty())
                        System.getLogger(Main.class.getName()).log(System.Logger.Level.INFO,"Workspace updated: "+store.loadNotice());
                } catch (RuntimeException e) {
                    Log.error(Main.class,"Fish could not open its workspace",e);
                    StartupBanner.dismiss();
                    if (host != null) host.close();
                    if (!demo && allowFactoryReset
                            && WorkspaceRecovery.offerStartupFactoryReset(directory,claim.broker(),store,"Fish could not open its workspace: "+e.getMessage())) {
                        new Thread(() -> launchWithRecovery(false,supplied,null,false,false),"fish-recovery-relaunch").start();
                        return;
                    }
                    try { claim.broker().close(); }
                    catch (java.io.IOException closeError) { e.addSuppressed(closeError); }
                    try { store.close(); }
                    catch (java.io.IOException closeError) { e.addSuppressed(closeError); }
                    if (demo || !allowFactoryReset) Ui.error(null,"Fish could not open its workspace: " + e.getMessage());
                    System.exit(1);
                } finally { StartupBanner.dismiss(); }
            });
        } catch (Error error) {
            StartupBanner.dismiss();
            throw error;
        } catch (Exception e) {
            if (!demonstration) Log.start(fallbackDir,"start failed");
            Log.error(Main.class,"Fish could not start",e);
            StartupBanner.dismiss();
            if (openedHost!=null) openedHost.close();
            if (!demonstration && allowFactoryReset) {
                AutoCloseable brokerClose=openedClaim==null ? null : openedClaim.broker();
                AutoCloseable storeClose=openedClaim==null ? null : openedClaim.store();
                if (WorkspaceRecovery.offerStartupFactoryReset(fallbackDir,brokerClose,storeClose,"Fish could not start: "+e.getMessage())) {
                    launchWithRecovery(false,supplied,null,false,false);
                    return;
                }
                closeClaimQuietly(openedClaim);
                System.exit(1);
                return;
            }
            closeClaimQuietly(openedClaim);
            try { Ui.install(); Ui.error(null,"Fish could not start: " + e.getMessage()); }
            catch (Exception ignored) { System.err.println("Fish could not start: " + e.getMessage()); }
            System.exit(1);
        }
    }

    private static void closeClaimQuietly(LaunchBroker.Claim claim) {
        if (claim==null) return;
        try { if (claim.broker()!=null) claim.broker().close(); } catch (java.io.IOException ignored) {}
        try { if (claim.store()!=null) claim.store().close(); } catch (java.io.IOException ignored) {}
    }

    private static void runAotWarmup() {
        Path tempDir=null;
        try {
            Ui.FxBoot.startAsync();
            tempDir=Files.createTempDirectory("Fish-aot-warmup-");
            try (DemoHost host=new DemoHost()) {
                StateStore store=new StateStore(tempDir);
                StateStore.State state=demoState(host.port());
                store.save(state);
                StateStore.State loaded=store.load();
                java.awt.Font font=TerminalFonts.resolve(loaded.appearance().font());
                TerminalFonts.validate(font,loaded.profiles());
                Ui.install(loaded.appTheme(),loaded.appearance().custom().orElse(null));
                Path helper=Path.of("credential-store.ps1").toAbsolutePath();
                java.util.concurrent.CountDownLatch closed=new java.util.concurrent.CountDownLatch(1);
                Ui.runAndWait(() -> {
                    Workspace ws=new Workspace(store,loaded,helper,true,fish.update.Updates.detached(),(o,m) -> false,false);
                    ws.onClosed(closed::countDown);
                    try {
                        ws.scene().getRoot().applyCss();
                        ws.scene().getRoot().layout();
                        for (SessionPane pane:ws.sessionPanes()) {
                            pane.view().resize(640,380);
                            pane.view().paintToImage(1.0);
                            pane.view().paintToImage(1.5);
                        }
                        TutorialDialog tut=new TutorialDialog(ws,TutorialDialog.Guide.GETTING_STARTED,false);
                        tut.card().applyCss();
                        tut.card().layout();
                        tut.dispose();
                        // Settings is opened by nearly everyone; having its classes in the cache is most of its first-open time.
                        try {
                            javafx.stage.Stage settings=ws.preferencesDialog("Appearance");
                            Preferences preferences=ws.tutorialPreferences();
                            settings.getScene().getRoot().applyCss();
                            preferences.warm();
                            preferences.forceDispose();
                        } catch (RuntimeException e) {
                            System.err.println("AOT warmup note: Settings: "+e.getMessage());
                        }
                    } finally {
                        ws.close(true);
                    }
                });
                closed.await(5,java.util.concurrent.TimeUnit.SECONDS);
            }
            Ui.shutdown();
        } catch (Throwable t) {
            System.err.println("AOT warmup note: "+t.getMessage());
            try { Ui.shutdown(); } catch (Throwable ignored) {}
        } finally {
            if (tempDir!=null) {
                try (var walk=Files.walk(tempDir)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (java.io.IOException ignored) {}
                    });
                } catch (java.io.IOException ignored) {}
            }
        }
    }

    public static Path defaultDirectory(Path appData) {
        return appData.resolve("Fish");
    }

    public static StateStore.State demoState(int port) {
        List<Profile> profiles = new ArrayList<>();
        List<Layout.Leaf> leaves = new ArrayList<>();
        String[] names = {"Main","Customers","Orders"};
        for (int i = 1; i <= 3; i++) {
            UUID id = new UUID(0,i);
            Profile profile = new Profile(id,names[i - 1],"127.0.0.1",port,"DEMOA" + i,"",false,false,
                    "37","Phosphor","None",1,Map.of(),"");
            profiles.add(profile);
            leaves.add(new Layout.Leaf(new UUID(1,i),id));
        }
        Layout layout = new Layout.Split(true,.5,leaves.get(0),new Layout.Split(false,.5,leaves.get(1),leaves.get(2)));
        return new StateStore.State(profiles,layout,1500,900);
    }
}
