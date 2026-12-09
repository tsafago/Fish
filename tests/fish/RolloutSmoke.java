package fish.ui;

import fish.Configuration;
import fish.Log;
import fish.model.AppTheme;
import fish.model.Profile;
import fish.model.StateStore;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javafx.scene.Node;
import javafx.scene.control.TextInputControl;
import static fish.ui.FxTestSupport.*;

/**
 * What a rollout relies on: the log file (and what it must never hold), settings files that move between
 * computers, and the Settings rows added for them.
 */
public final class RolloutSmoke {
    private static final String TYPED="ZXQ7TYPED", ON_SCREEN="Web help";

    private static void check(boolean passed,String detail) {
        if (!passed) throw new AssertionError(detail);
    }

    private static List<Path> logs(Path folder) throws Exception {
        try (var files=Files.list(folder)) {
            return files.filter(p -> p.getFileName().toString().matches("fish-\\d\\.log")).sorted().toList();
        }
    }

    private static String logText(Path folder) throws Exception {
        StringBuilder all=new StringBuilder();
        for (Path file:logs(folder)) all.append(Files.readString(file,StandardCharsets.UTF_8));
        return all.toString();
    }

    private static int config(String command,Path directory,Path file,ByteArrayOutputStream output) {
        return Configuration.run(new String[]{command,"--data-dir",directory.toString(),"--file",file.toString()},
                new PrintStream(output,true,StandardCharsets.UTF_8),new PrintStream(output,true,StandardCharsets.UTF_8));
    }

    /** A connected pane with text typed into it leaves a trace of what happened, and none of what was on the screen. */
    private static void sessionLeavesNoContent(Path folder) throws Exception {
        try (SettingsFixture fixture=new SettingsFixture("rollout-session",AppTheme.Charcoal,"DEMOA1")) {
            SessionPane pane=fx(() -> fixture.window.active());
            fxRun(() -> { if (!pane.connected() && !pane.connecting()) pane.connect(); });
            await(pane::connected,"The demo pane did not connect");
            await(() -> pane.screen()!=null && new String(pane.screen().getScreenAsChars()).contains(ON_SCREEN),"The demo menu did not arrive");
            check(fx(() -> pane.paste(TYPED)),"Text could not be entered into the demo menu");
            await(() -> new String(pane.screen().getScreenAsChars()).contains(TYPED),"The entered text is not on the screen");
            fxRun(() -> pane.problem("Input inhibited. No characters were queued."));
            fxRun(pane::disconnect);
            fixture.settle("The session fixture did not settle");
        }
        String text=logText(folder);
        check(text.contains("Pane \"Production\" connecting to 127.0.0.1:") && text.contains("Pane \"Production\": Connected")
                && text.contains("Pane \"Production\" disconnected here") && text.contains("notice: Input inhibited."),
                "The log should trace a session's connection, notices and disconnection:\n"+text);
        check(!text.contains(TYPED) && !text.contains(ON_SCREEN),"Typed text or screen contents reached the log file");
    }

    /** Export in one workspace, import in another: everything arrives, the old file is kept, and Fish closes. */
    private static void settingsMoveBetweenWorkspaces(Path scratch) throws Exception {
        Path exported=scratch.resolve("exported.xml");
        try (SettingsFixture source=new SettingsFixture("rollout-export",AppTheme.Charcoal,"DEMOA1")) {
            source.addSampleProfiles();
            source.settle("Sample profiles were not saved");
            AtomicReference<String> outcome=new AtomicReference<>();
            fxRun(() -> source.window.exportSettings(exported,() -> outcome.set("done"),outcome::set));
            await(() -> outcome.get()!=null,"Export did not finish");
            check("done".equals(outcome.get()) && Files.size(exported)>500,"Export failed: "+outcome.get());
        }
        String file=Files.readString(exported,StandardCharsets.UTF_8);
        check(file.contains("config.format") && file.contains("Development") && !file.toLowerCase(java.util.Locale.ROOT).contains("password\">"),
                "An export names its format and profiles and never carries a password entry");

        Path target;
        try (SettingsFixture destination=new SettingsFixture("rollout-import",AppTheme.Paper,"DEMOA1")) {
            target=destination.root;
            Path notExport=scratch.resolve("not-an-export.xml");
            Files.copy(destination.store.file(),notExport);
            try { fx(() -> destination.window.readSettings(notExport)); check(false,"A live workspace file is not an export"); }
            catch (IllegalArgumentException expected) { check(expected.getMessage().contains("Not a Fish settings export"),expected.getMessage()); }
            StateStore.State imported=fx(() -> destination.window.readSettings(exported));
            check(imported.profiles().stream().map(Profile::name).toList().containsAll(List.of("Production","Development","Reporting")),
                    "The exported profiles were not read back");
            AtomicReference<String> failure=new AtomicReference<>();
            fxRun(() -> destination.window.replaceSettings(imported,failure::set));
            await(() -> fx(() -> destination.app.windows().isEmpty() || destination.window.closing()),"Importing should close Fish");
            check(failure.get()==null,"Import failed: "+failure.get());
            long end=System.nanoTime()+10_000_000_000L;
            StateStore.State onDisk=null;
            while (onDisk==null && System.nanoTime()<end) {
                try (StateStore reopened=new StateStore(target)) { onDisk=reopened.load(); }
                catch (java.io.IOException stillLocked) { Thread.sleep(50); }
            }
            check(onDisk!=null && onDisk.profiles().size()==3 && onDisk.appTheme()==AppTheme.Charcoal,
                    "The imported settings are not what Fish would open next");
            try (var files=Files.list(target)) {
                check(files.anyMatch(p -> p.getFileName().toString().startsWith("workspace-before-import-")),"The previous workspace was not kept");
            }
        }

        // The command IT uses for presets: an export from another computer goes in with import, and apply still refuses it.
        Path fresh=Files.createDirectory(scratch.resolve("fresh")), other=Files.createDirectory(scratch.resolve("other"));
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        try (StateStore seed=new StateStore(other)) { seed.save(StateStore.freshState()); }
        check(config("apply",other,exported,output)!=0,"apply must keep refusing a file exported from another workspace");
        check(config("import",other,exported,output)==0 && output.toString(StandardCharsets.UTF_8).contains("\"previous\""),
                "import should replace an existing workspace and say where the previous one is kept: "+output);
        check(config("import",fresh,exported,output)==0,"import should also work where Fish has never run: "+output);
        try (StateStore read=new StateStore(fresh)) { check(read.load().profiles().size()==3,"The preset did not arrive in a fresh data folder"); }
        Path broken=scratch.resolve("broken.xml");
        Files.writeString(broken,file.replace("<entry key=\"version\">"+StateStore.VERSION+"</entry>","<entry key=\"version\">3</entry>"));
        output.reset();
        check(config("import",fresh,broken,output)==2 && output.toString(StandardCharsets.UTF_8).contains("another Fish workspace format"),
                "A file of another format is refused with the reason: "+output);
        System.setProperty("fish.test.kiosk","true");
        try { check(config("import",fresh,exported,output)==2,"Kiosk mode locks import as it locks apply"); }
        finally { System.clearProperty("fish.test.kiosk"); }
    }

    /** In Kiosk mode a damaged settings file is read around, never rewritten. */
    private static void kioskLeavesTheFile(Path scratch) throws Exception {
        Path folder=Files.createDirectory(scratch.resolve("kiosk"));
        try (StateStore seed=new StateStore(folder)) { seed.save(StateStore.freshState()); }
        Path file=folder.resolve("workspace.xml");
        Files.writeString(file,Files.readString(file).replace("</properties>","<entry key=\"notAFishSetting\">1</entry>\n</properties>"));
        byte[] damaged=Files.readAllBytes(file);
        try (StateStore store=new StateStore(folder)) {
            try { store.load(); check(false,"The fixture file should not load as it is"); } catch (java.io.IOException expected) { /* Damaged, as intended. */ }
            StateStore.State read=store.loadRepaired(false);
            check(read.profiles().size()==1 && store.repairs().size()==1 && store.repairBackup()==null,"Kiosk mode still opens what can be read");
            check(java.util.Arrays.equals(damaged,Files.readAllBytes(file)),"Kiosk mode must leave the settings file byte for byte");
            try (var files=Files.list(folder)) {
                check(files.noneMatch(p -> p.getFileName().toString().startsWith("workspace-recovery-")),"Kiosk mode writes no recovery copy");
            }
            check(Workspace.repairDetails(store.repairs(),null).contains("Kiosk mode is on"),"The details say why the file was left alone");
        }
    }

    /** The follow-ups to Settings: no hex field, a terminal preview in Profiles, and the transfer row beside factory reset. */
    private static void settingsRows() throws Exception {
        try (SettingsFixture fixture=new SettingsFixture("rollout-settings",AppTheme.Charcoal,"DEMOA1")) {
            fixture.addSampleProfiles();
            fxRun(() -> {
                fixture.window.preferencesDialog("Appearance");
                Preferences settings=fixture.window.tutorialPreferences();
                settings.openTopic("Appearance","Terminal colors");
                layout(settings.dialog());
                Node colorRow=settings.dialog().getScene().getRoot().lookup("#prefs-primary-color-editor");
                check(colorRow!=null && colorRow.lookupAll("*").stream().noneMatch(TextInputControl.class::isInstance),
                        "Appearance's custom color is chosen on the strip alone, with no hex field");

                settings.select("Profiles");
                layout(settings.dialog());
                javafx.scene.Parent preview;
                try { preview=(javafx.scene.Parent)field(settings.profiles,"terminalPreview"); }
                catch (Exception e) { throw new AssertionError(e); }
                check(preview.getScene()!=null && preview.getBoundsInLocal().getWidth()>100,"Profiles shows no terminal preview");
                Node last=preview.getChildrenUnmodifiable().getLast();
                check(last.getBoundsInParent().getMaxX()<=preview.getBoundsInLocal().getWidth()-4
                                && preview.getChildrenUnmodifiable().stream().allMatch(sample -> sample instanceof javafx.scene.control.Label label
                                        && label.getWidth()>=label.prefWidth(-1)-0.5),
                        "All five samples fit in the Profiles preview, whole: "+last.getBoundsInParent()+" in "+preview.getBoundsInLocal());
                String before=preview.getChildrenUnmodifiable().getFirst().getStyle();
                settings.profiles.terminalColorCombo().setValue("Mint".equals(settings.profiles.terminalColorCombo().getValue()) ? "Ice" : "Mint");
                String chosen=preview.getChildrenUnmodifiable().getFirst().getStyle();
                check(!chosen.equals(before),"The Profiles preview should follow the profile's terminal color");
                settings.profiles.terminalColorHue().setValue(300);
                check(!preview.getChildrenUnmodifiable().getFirst().getStyle().equals(chosen),"The Profiles preview should follow the hue strip as it moves");
                settings.profiles.terminalColorCombo().setValue(Profile.INHERIT_PALETTE);
                String inherited=preview.getChildrenUnmodifiable().getFirst().getStyle();
                settings.paletteCombo().setValue("Orchid".equals(settings.paletteCombo().getValue()) ? "Ice" : "Orchid");
                check(!preview.getChildrenUnmodifiable().getFirst().getStyle().equals(inherited),
                        "A profile set to Use default should preview Appearance's default as it changes");

                settings.openTopic("General","Workspace maintenance");
                layout(settings.dialog());
                Node root=settings.dialog().getScene().getRoot();
                Node export=root.lookup("#prefs-export-settings"), bring=root.lookup("#prefs-import-settings");
                Node reset=button(settings.dialog(),"Factory reset...");
                check(export!=null && bring!=null && reset!=null,"Export and Import belong beside Factory reset");
                double exportY=export.localToScene(export.getBoundsInLocal()).getMaxY(), resetY=reset.localToScene(reset.getBoundsInLocal()).getMinY();
                check(exportY<resetY && resetY-exportY<90
                                && Math.abs(bring.localToScene(bring.getBoundsInLocal()).getMaxX()-reset.localToScene(reset.getBoundsInLocal()).getMaxX())<1,
                        "The settings file row sits directly above Factory reset and ends on the same edge");
            });
            fixture.settle("Settings changes did not save");
        }
    }

    /** The log is one line per event, keeps errors with their traces, and never grows past five files of two megabytes. */
    private static void logFile(Path folder) throws Exception {
        Log.info(RolloutSmoke.class,"A plain step");
        Log.detail(RolloutSmoke.class,"A fine\nsecond line");
        Log.error(RolloutSmoke.class,"An abandoned action",new java.io.IOException("disk says no"));
        String text=logText(folder);
        check(text.lines().anyMatch(line -> line.matches("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3} INFO  \\[main] ui\\.RolloutSmoke: A plain step")),
                "Each event is one dated line naming its level, thread and source:\n"+text.lines().limit(6).toList());
        check(text.contains("==== Fish "+fish.Main.VERSION+" started") && text.contains("FINE  [main] ui.RolloutSmoke: A fine"+System.lineSeparator()+"    second line")
                        && text.contains("ERROR [main] ui.RolloutSmoke: An abandoned action") && text.contains("java.io.IOException: disk says no")
                        && text.contains("at fish.ui.RolloutSmoke.logFile"),
                "The start banner, continuation lines and stack traces belong in the file");
        String filler="x".repeat(1000);
        for (int i=0;i<11_500;i++) Log.detail(RolloutSmoke.class,filler);
        List<Path> files=logs(folder);
        long total=0;
        for (Path file:files) {
            long size=Files.size(file);
            check(size<=Log.FILE_BYTES+4096,"A log file grew past its limit: "+file.getFileName()+" "+size);
            total+=size;
        }
        check(files.size()==Log.FILES && total<=(long)Log.FILES*(Log.FILE_BYTES+4096),"The log should hold at "+Log.FILES+" files: "+files);
    }

    public static void main(String[] args) throws Exception {
        Path scratch=Files.createTempDirectory(Path.of("build"),"rollout-");
        Path folder=scratch.resolve("logs");
        try {
            check(Log.directory()==null,"Fixtures write no log file unless one is asked for");
            Log.info(RolloutSmoke.class,"Before the log is open");
            System.setProperty("fish.log.directory",folder.toString());
            Log.start(scratch,"fixture");
            check(folder.equals(Log.directory()) && logs(folder).size()==1 && !logText(folder).contains("Before the log is open"),
                    "The log opens where it is told to and holds nothing from before");
            sessionLeavesNoContent(folder);
            settingsMoveBetweenWorkspaces(scratch);
            kioskLeavesTheFile(scratch);
            settingsRows();
            logFile(folder);
            System.out.println("RolloutSmoke: log file, settings transfer and Settings rows verified");
        } finally {
            Log.stop();
            Ui.shutdown();
            try { deleteTree(scratch); } catch (java.io.IOException ignored) {}
        }
        System.exit(0);
    }
}
