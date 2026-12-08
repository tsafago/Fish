package fish.ui;

import java.nio.file.*;
import java.util.*;
import javafx.stage.Stage;
import fish.demo.DemoHost;
import fish.model.*;
import fish.update.Updates;

/** Times opening Settings: building the window, then its first CSS and layout pass. Offscreen; isolated state. */
public final class SettingsOpenTiming {
    public static void main(String[] args) throws Exception {
        String category=args.length>0 ? args[0] : "Appearance";
        int rounds=args.length>1 ? Integer.parseInt(args[1]) : 4;
        Ui.install();
        Path root=Files.createTempDirectory(Path.of("build"),"settings-timing-");
        try (DemoHost host=new DemoHost()) {
            StateStore store=new StateStore(root);
            List<Profile> profiles=new ArrayList<>();
            for (int i=0;i<6;i++) profiles.add(new Profile(UUID.randomUUID(),"System "+i,"127.0.0.1",host.port(),"DEMOA"+i,"",false,false,"37","Phosphor","None",1,Map.of(),""));
            Profile first=profiles.getFirst();
            StateStore.State state=new StateStore.State(profiles,new Layout.Leaf(UUID.randomUUID(),first.id()),1120,760,
                    AppTheme.Charcoal,first.id(),Map.of(),true,Appearance.defaults(),StateStore.Tutorial.SKIPPED,false,
                    new UpdateSettings(false,UpdateSettings.Channel.PREVIEW_PATCHES,""));
            store.save(state);
            ApplicationWindows app=FxTestSupport.fx(() -> {
                ApplicationWindows result=new ApplicationWindows(store,root.resolve("absent-credentials.ps1"),false,false,
                        (s,initial,helper,demo) -> new Workspace(s,initial,helper,demo,new Updates(
                                (uri,target,limit,cancel,progress) -> target.write("[]".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                                new Updates.Platform() {
                                    @Override public void inspectAndMark(Path path) { throw new AssertionError("No installer"); }
                                    @Override public void launch(Path path,String hash,long pid,Path data) { throw new AssertionError("No installer"); }
                                }),(owner,message) -> false,false),store::save);
                result.restore(state);
                FxTestSupport.layout(result.windows().getFirst());
                return result;
            });
            Workspace w=FxTestSupport.fx(() -> app.windows().getFirst());
            FxTestSupport.await(() -> !app.saving(),"Initial state did not save");
            // Let startup work that is not part of opening Settings finish first.
            Thread.sleep(1500);
            if (args.length>2) for (int round=0;round<3;round++) {
                double[] ms=FxTestSupport.fx(() -> {
                    long t0=System.nanoTime();
                    TerminalFonts.installed();
                    long t1=System.nanoTime();
                    KeyboardEditor keyboard=new KeyboardEditor(w);
                    long t2=System.nanoTime();
                    ProfilesEditor editor=new ProfilesEditor(w,w.active().profile());
                    long t3=System.nanoTime();
                    DesktopShortcutForm form=new DesktopShortcutForm(w);
                    long t4=System.nanoTime();
                    javafx.scene.Scene scene=new javafx.scene.Scene(new javafx.scene.layout.VBox(keyboard,editor,form),900,700);
                    scene.getStylesheets().setAll(w.stage().getScene().getStylesheets());
                    scene.getRoot().applyCss(); scene.getRoot().layout();
                    long t5=System.nanoTime();
                    editor.discard();
                    return new double[]{(t1-t0)/1e6,(t2-t1)/1e6,(t3-t2)/1e6,(t4-t3)/1e6,(t5-t4)/1e6};
                });
                System.out.printf(Locale.ROOT,"parts %d fonts=%6.1f keyboard=%6.1f profiles=%6.1f shortcuts=%6.1f css+layout=%6.1f%n",round,ms[0],ms[1],ms[2],ms[3],ms[4]);
            }
            for (int round=0;round<rounds;round++) {
                double[] ms=FxTestSupport.fx(() -> {
                    long t0=System.nanoTime();
                    Stage dialog=w.preferencesDialog(category);
                    long t1=System.nanoTime();
                    FxTestSupport.layout(dialog);
                    long t2=System.nanoTime();
                    return new double[]{(t1-t0)/1e6,(t2-t1)/1e6};
                });
                System.out.printf(Locale.ROOT,"open %d %-18s build=%7.1f ms  first-layout=%7.1f ms  total=%7.1f ms%n",round,category,ms[0],ms[1],ms[0]+ms[1]);
                FxTestSupport.fx(() -> { w.tutorialPreferences().forceDispose(); return null; });
                Thread.sleep(300);
            }
            FxTestSupport.fx(() -> { app.quit(); return null; });
        } finally {
            FxTestSupport.closeAllWindows();
            try { FxTestSupport.deleteTree(root); } catch (java.io.IOException ignored) {}
        }
        Ui.finishTestRun();
    }
}
