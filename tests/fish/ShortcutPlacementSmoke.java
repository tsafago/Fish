package fish.ui;

import fish.LayoutShortcuts;
import fish.model.Layout;
import fish.model.Profile;
import fish.model.SavedLayout;
import fish.model.StateStore;
import fish.model.StateStore.Tutorial;
import fish.model.UpdateSettings;
import fish.model.WindowPlacement;
import fish.model.WindowPlacement.Mode;
import fish.model.WindowPlacement.Rect;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static fish.ui.FxTestSupport.*;

public final class ShortcutPlacementSmoke {
    private static WindowPlacement capture(Workspace window) {
        return Objects.requireNonNull(window.captureShortcut("Placement",false).placement(),"Native capture unavailable");
    }

    private static void exact(Workspace window,WindowPlacement expected) throws Exception {
        // Wait through FX and desktop compositor updates, not just the initial show() stack.
        Thread.sleep(250);
        WindowPlacement actual=fx(() -> capture(window));
        if (expected.frame()==null || !expected.frame().equals(actual.frame()) || expected.mode()!=actual.mode()
                || !expected.monitor().equals(actual.monitor()) || expected.dpi()!=actual.dpi())
            throw new AssertionError("Saved "+expected+" but reopened "+actual);
        System.out.println("Restored "+actual.mode()+" "+actual.frame()+" @ "+actual.dpi()+" DPI");
    }

    public static void main(String[] args) throws Exception {
        Ui.install();
        Path dir=Files.createTempDirectory(Path.of("build"),"shortcut-placement-");
        var store=new StateStore(dir);
        Workspace source=null;
        ApplicationWindows application=null;
        var closed=new CountDownLatch(1);
        try {
            var empty=store.load();
            var profile=new Profile(UUID.randomUUID(),"Offline placement fixture","",23,"","",false,false,
                    "37","Phosphor","None",1,Map.of(),"");
            var initial=new StateStore.State(List.of(profile),new Layout.Leaf(UUID.randomUUID(),profile.id()),empty.width(),empty.height(),
                    empty.appTheme(),profile.id(),empty.shortcuts(),empty.highlightActive(),empty.appearance(),
                    Tutorial.SKIPPED,false,new UpdateSettings(false,UpdateSettings.Channel.STABLE,""));
            Workspace original=fx(() -> {
                var w=new Workspace(store,initial,Path.of("scripts","credential-store.ps1"),false);
                w.setVisible(true);
                return w;
            });
            source=original;
            Thread.sleep(250);
            WindowPlacement initialPlacement=fx(() -> capture(original));
            Rect work=initialPlacement.work();
            Rect frameInsets=Objects.requireNonNull(initialPlacement.frame());
            Rect originalOuter=initialPlacement.outer();
            int x=work.left(),y=work.top(),right=work.right(),bottom=work.bottom();
            int midX=x+(right-x)/2,midY=y+(bottom-y)/2;
            Rect free=new Rect(x+33,y+45,Math.min(right,x+760),Math.min(bottom,y+588));
            List<Rect> shapes=List.of(free,new Rect(x,y,midX,bottom),new Rect(midX,y,right,bottom),
                    new Rect(x,y,midX,midY),new Rect(midX,y,right,midY),
                    new Rect(x,midY,midX,bottom),new Rect(midX,midY,right,bottom));
            List<SavedLayout> recipes=new ArrayList<>();
            for (int index=0;index<shapes.size();index++) {
                Rect shape=shapes.get(index);
                if (index==1) {
                    fxRun(original.chrome()::toggleMaximize);
                    fxRun(original.chrome()::toggleMaximize);
                    Thread.sleep(160);
                }
                fxRun(() -> {
                    Rect outer=new Rect(shape.left()+originalOuter.left()-frameInsets.left(),shape.top()+originalOuter.top()-frameInsets.top(),
                            shape.right()+originalOuter.right()-frameInsets.right(),shape.bottom()+originalOuter.bottom()-frameInsets.bottom());
                    WindowPlacement normal=new WindowPlacement(initialPlacement.monitor(),initialPlacement.dpi(),Mode.NORMAL,work,null,outer,outer);
                    if (!ShortcutPlacement.restore(original.stage(),normal)) throw new AssertionError("Could not place source test window");
                });
                Thread.sleep(160);
                SavedLayout recipe=fx(() -> original.captureShortcut("Shape "+shape,false));
                if (!shape.equals(recipe.placement().frame()))
                    throw new AssertionError("Could not set fixture visible bounds: "+shape+"; got "+recipe.placement());
                recipes.add(recipe);
            }
            fxRun(() -> {
                ShortcutPlacement.restore(original.stage(),recipes.getFirst().placement());
                original.chrome().toggleMaximize();
            });
            Thread.sleep(200);
            recipes.add(fx(() -> original.captureShortcut("Maximized",false)));
            fxRun(() -> {
                original.chrome().toggleMaximize();
                original.stage().setFullScreen(true);
            });
            Thread.sleep(250);
            recipes.add(fx(() -> original.captureShortcut("Full screen",false)));
            fxRun(() -> original.stage().setFullScreen(false));
            if (recipes.getLast().placement().mode()!=Mode.FULLSCREEN || recipes.get(7).placement().mode()!=Mode.MAXIMIZED)
                throw new AssertionError("Windows did not expose distinct max and fullscreen modes: "+recipes);
            StateStore.State saved=initial.withSavedLayouts(recipes,null);
            store.save(saved);
            StateStore.State loaded=store.load();
            if (!loaded.savedLayouts().equals(recipes)) throw new AssertionError("Physical placement lost on reload");
            if (args.length==2) writePackageFixture(Path.of(args[0]),Path.of(args[1]),loaded);
            ApplicationWindows reopened=fx(() -> {
                var result=new ApplicationWindows(store,null,false,true,
                        (s,state,helper,demo) -> new Workspace(s,state,helper,demo),state -> {});
                result.onClosed(closed::countDown);
                result.restore(loaded,recipes.getFirst().id());
                return result;
            });
            application=reopened;
            exact(fx(() -> reopened.windows().getFirst()),recipes.getFirst().placement());
            for (SavedLayout recipe:recipes.subList(1,recipes.size())) {
                Workspace restored=fx(() -> {
                    if (reopened.openRequest(recipe.id())!=1) throw new AssertionError("Broker rejected fixture shortcut");
                    return reopened.windows().getLast();
                });
                exact(restored,recipe.placement());
                if (recipe.placement().mode()==Mode.MAXIMIZED) {
                    fxRun(() -> restored.chrome().toggleMaximize());
                    exact(restored,recipes.getFirst().placement());
                } else if (recipe.placement().mode()==Mode.FULLSCREEN) {
                    fxRun(() -> restored.stage().setFullScreen(false));
                    exact(restored,recipes.getFirst().placement());
                }
                fxRun(() -> restored.setVisible(false));
            }
            // Missing display and an out-of-range saved origin must fall back onto the available work area.
            fxRun(() -> {
                Rect offscreen=new Rect(-9000,-9000,-8200,-8500);
                if (!ShortcutPlacement.restore(original.stage(),new WindowPlacement("Missing monitor",144,Mode.NORMAL,
                        work,null,offscreen,offscreen))) throw new AssertionError("Unavailable monitor fallback failed");
            });
            WindowPlacement fallback=fx(() -> capture(original));
            Rect frame=fallback.frame(),area=fallback.work();
            if (frame.left()<area.left() || frame.top()<area.top() || frame.right()>area.right() || frame.bottom()>area.bottom())
                throw new AssertionError("Display fallback not contained in usable bounds: "+fallback);
        } finally {
            try {
                if (source!=null) fxRun(source::finishWindow);
                if (application==null) store.close();
                else {
                    fxRun(application::quit);
                    if (!closed.await(5,TimeUnit.SECONDS)) throw new AssertionError("Application did not release placement fixture");
                }
            } finally {
                Ui.finishTestRun();
                deleteTree(dir);
            }
        }
    }

    private static void writePackageFixture(Path directory,Path exe,StateStore.State saved) throws Exception {
        Files.createDirectories(directory);
        try (var target=new StateStore(directory)) { target.save(saved); }
        List<String> expected=new ArrayList<>(List.of("Index,Layout,Mode,Dpi,Frame"));
        int i=0;
        for (SavedLayout recipe:saved.savedLayouts()) {
            var placement=recipe.placement();
            var frame=Objects.requireNonNull(placement.frame());
            String index=Integer.toString(i++);
            expected.add(index+","+recipe.id()+","+placement.mode()+","+placement.dpi()+","
                    +frame.left()+" "+frame.top()+" "+frame.right()+" "+frame.bottom());
            LayoutShortcuts.create(directory.resolve(index+".lnk"),exe.toAbsolutePath(),directory.toAbsolutePath(),recipe.id());
        }
        Files.write(directory.resolve("positions.csv"),expected);
    }
}
