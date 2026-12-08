package fish.ui;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.stage.Stage;
import fish.demo.DemoHost;
import fish.model.*;
import fish.update.Updates;

/** Offscreen PNGs of every Settings page and the function-key caps; isolated state, never shown. */
public final class SettingsGallery {
    private static Path out;
    private static double scale;

    private static <T> T fx(Callable<T> work) throws Exception { return FxTestSupport.fx(work); }

    private static void shot(Stage stage,String name) throws Exception {
        fx(() -> {
            // An unshown scene never repaints a ScrollPane's cached viewport bitmap.
            for (Node viewport:stage.getScene().getRoot().lookupAll(".viewport")) viewport.setCache(false);
            FxTestSupport.layout(stage);
            FxTestSupport.writeSnapshot(stage.getScene().getRoot(),scale,out.resolve(name+".png"));
            return null;
        });
        System.out.println("wrote "+name+".png");
    }

    @SuppressWarnings("unchecked")
    private static ListCell<Profile> profileRow(Preferences p,int index) {
        for (Node node:p.profiles.profileListView().lookupAll(".list-cell"))
            if (node instanceof ListCell<?> cell && !cell.isEmpty() && cell.getIndex()==index) return (ListCell<Profile>)cell;
        throw new AssertionError("No profile row "+index);
    }

    public static void main(String[] args) throws Exception {
        out=Path.of(args.length>0 ? args[0] : "build/settings-gallery").toAbsolutePath();
        scale=args.length>1 ? Double.parseDouble(args[1]) : 1.0;
        AppTheme theme=args.length>2 ? AppTheme.valueOf(args[2]) : AppTheme.Charcoal;
        Files.createDirectories(out);
        Ui.install();
        Path root=Files.createTempDirectory(Path.of("build"),"settings-gallery-");
        try (DemoHost host=new DemoHost(); ShortcutFixture links=new ShortcutFixture(root)) {
            StateStore store=new StateStore(root);
            Profile first=new Profile(UUID.randomUUID(),"Production","127.0.0.1",host.port(),"DEMOA2","",false,false,"37","Phosphor","None",1,Map.of(),"");
            StateStore.State state=new StateStore.State(List.of(first),new Layout.Leaf(UUID.randomUUID(),first.id()),1120,760,
                    theme,first.id(),Map.of(),true,Appearance.defaults(),StateStore.Tutorial.SKIPPED,false,
                    new UpdateSettings(false,UpdateSettings.Channel.PREVIEW_PATCHES,""));
            store.save(state);
            ApplicationWindows app=fx(() -> {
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
            Workspace w=fx(() -> app.windows().getFirst());
            fx(() -> {
                w.putProfile(new Profile(UUID.randomUUID(),"Development","dev.example.com",23,"DEVDSP01","QPGMR",true,true,"37","Ice","None",1,Map.of(),""));
                w.putProfile(Profile.createKerberos("Reporting"));
                w.clickableFunctionKeys(true);
                w.active().connectOnStartup();
                return null;
            });
            FxTestSupport.await(() -> w.active().connected() && w.active().screen().getScreenFields().getSize()>0,"Demo host did not connect");
            FxTestSupport.await(() -> !app.saving(),"Initial state did not save");
            ShortcutFixture.export(w,"Work panes",true);
            ShortcutFixture.export(w,"Month end",false);
            FxTestSupport.await(() -> !app.saving(),"Shortcuts did not save");

            fx(() -> { w.active().view().requestFocus(); return null; });
            fx(() -> { FxTestSupport.writeSnapshot(w.stage().getScene().getRoot(),scale,out.resolve("terminal-function-keys.png")); return null; });
            fx(() -> {
                // A 2x close-up of just the key rows, so padding and centering can be judged by eye.
                java.awt.image.BufferedImage full=FxTestSupport.snapshot(w.stage().getScene().getRoot(),2.0);
                int top=(int)(full.getHeight()*.80),height=(int)(full.getHeight()*.115);
                javax.imageio.ImageIO.write(full.getSubimage(0,top,Math.min(full.getWidth(),1500),height),"png",
                        out.resolve("terminal-function-keys-closeup.png").toFile());
                return null;
            });
            System.out.println("wrote terminal-function-keys.png");

            Preferences p=fx(() -> { w.preferences("Appearance"); return w.tutorialPreferences(); });
            Stage dialog=p.dialog();
            Map<String,List<String>> topics=new LinkedHashMap<>();
            topics.put("Appearance",List.of("Window appearance","Terminal colors","Font and cursor","Panes and motion"));
            topics.put("General",List.of("When Fish opens","Terminal input","Workspace maintenance"));
            topics.put("Updates",List.of("Release channel","Startup checks"));
            int index=1;
            for (String category:Preferences.CATEGORIES) {
                String slug=category.toLowerCase(Locale.ROOT).replace(' ','-');
                fx(() -> { p.select(category); return null; });
                if (category.equals("Updates")) Thread.sleep(600);
                shot(dialog,String.format("%02d-%s",index,slug));
                if (category.equals("Profiles")) {
                    fx(() -> { p.profiles.profileListView().getSelectionModel().select(1); return null; });
                    shot(dialog,String.format("%02d-%s-password",index,slug));
                    fx(() -> { p.profiles.profileListView().getSelectionModel().select(2); return null; });
                    shot(dialog,String.format("%02d-%s-kerberos",index,slug));
                }
                if (category.equals("Keyboard Shortcuts")) {
                    fx(() -> { p.keyboard.selectAction("Zoom in"); p.keyboard.actionTable().scrollTo(0); return null; });
                    shot(dialog,String.format("%02d-%s-two-shortcuts",index,slug));
                }
                int sub=0;
                for (String topic:topics.getOrDefault(category,List.of())) {
                    fx(() -> { p.openTopic(category,topic); return null; });
                    if (topic.equals("Release channel")) Thread.sleep(600);
                    String name=String.format("%02d%c-%s-%s",index,(char)('a'+sub++),slug,topic.toLowerCase(Locale.ROOT).replace(' ','-'));
                    shot(dialog,name);
                    if (topic.equals("Panes and motion")) {
                        fx(() -> { ((CheckBox)p.tutorialTarget("footer")).fire(); return null; });
                        shot(dialog,name+"-footer-off");
                        fx(() -> { ((CheckBox)p.tutorialTarget("footer")).fire(); return null; });
                    }
                }
                index++;
            }
            // --- states that only appear while pointing, dragging or recording ---
            fx(() -> { p.select("Profiles"); p.profiles.profileListView().getSelectionModel().select(0); return null; });
            fx(() -> { FxTestSupport.layout(dialog); return null; });
            boolean hover=fx(() -> {
                var row=profileRow(p,1);
                try {
                    var method=Node.class.getDeclaredMethod("setHover",boolean.class);
                    method.setAccessible(true);
                    method.invoke(row,true);
                    return true;
                } catch (java.lang.reflect.InaccessibleObjectException e) { return false; }
            });
            if (hover) {
                shot(dialog,"02-profiles-pointer-over-row");
                fx(() -> {
                    var method=Node.class.getDeclaredMethod("setHover",boolean.class);
                    method.setAccessible(true);
                    method.invoke(profileRow(p,1),false);
                    return null;
                });
            } else System.out.println("skipped 02-profiles-pointer-over-row.png (needs --add-opens javafx.graphics/javafx.scene=ALL-UNNAMED)");
            fx(() -> {
                var row=profileRow(p,2);
                FxTestSupport.setField(p.profiles,"dragged",p.profiles.profileListView().getItems().getFirst());
                javafx.event.Event.fireEvent(row,new javafx.scene.input.MouseDragEvent(row.getListView(),row,
                        javafx.scene.input.MouseDragEvent.MOUSE_DRAG_OVER,10,34,0,0,javafx.scene.input.MouseButton.PRIMARY,1,
                        false,false,false,false,true,false,false,false,false,
                        new javafx.scene.input.PickResult(row,new javafx.geometry.Point3D(10,34,0),0),row));
                return null;
            });
            shot(dialog,"02-profiles-dragging-first-below-third");
            fx(() -> {
                var row=profileRow(p,2);
                javafx.event.Event.fireEvent(row,new javafx.scene.input.MouseDragEvent(row.getListView(),row,
                        javafx.scene.input.MouseDragEvent.MOUSE_DRAG_EXITED,10,34,0,0,javafx.scene.input.MouseButton.PRIMARY,1,
                        false,false,false,false,true,false,false,false,false,
                        new javafx.scene.input.PickResult(row,new javafx.geometry.Point3D(10,34,0),0),row));
                FxTestSupport.setField(p.profiles,"dragged",null);
                return null;
            });
            fx(() -> {
                p.select("Keyboard Shortcuts");
                p.keyboard.selectAction("Zoom in");
                p.keyboard.actionTable().scrollTo(0);
                p.keyboard.pending(KeyChord.from(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,"","",
                        javafx.scene.input.KeyCode.F9,false,true,true,false)));
                return null;
            });
            shot(dialog,"04-keyboard-shortcuts-recorded-not-yet-added");
            fx(() -> { p.keyboard.pending(null); return null; });
            fx(() -> {
                p.openTopic("Appearance","Terminal colors");
                p.primaryHue().setValue(205);
                return null;
            });
            shot(dialog,"01b-appearance-terminal-colors-custom");
            // --- end of interaction states ---
            FxTestSupport.await(() -> !app.saving(),"Settings did not settle");
            fx(() -> { p.profiles.discard(); p.forceDispose(); app.quit(); return null; });
        } finally {
            FxTestSupport.closeAllWindows();
            try { FxTestSupport.deleteTree(root); } catch (java.io.IOException ignored) {}
        }
        Ui.finishTestRun();
    }
}
