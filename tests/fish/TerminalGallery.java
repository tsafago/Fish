package fish.ui;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.stage.Stage;
import fish.model.*;

/**
 * Offscreen PNGs and text listings of the main window: its menus, pane header and footer, custom terminal
 * colors, the selection box and a profile row's delete button. Isolated state on a local demo host, never shown.
 * Arguments: output folder, scale (1.0), theme (Charcoal).
 */
public final class TerminalGallery {
    private static Path out;
    private static double scale;

    private static <T> T fx(Callable<T> work) throws Exception { return FxTestSupport.fx(work); }

    private static void shot(Workspace w,String name) throws Exception {
        fx(() -> {
            FxTestSupport.layout(w);
            FxTestSupport.writeSnapshot(w.stage().getScene().getRoot(),scale,out.resolve(name+".png"));
            return null;
        });
        System.out.println("wrote "+name+".png");
    }

    /** A 2x picture of part of the window, given as fractions of its height. */
    private static void closeup(Workspace w,String name,double top,double bottom) throws Exception {
        fx(() -> {
            BufferedImage full=FxTestSupport.snapshot(w.stage().getScene().getRoot(),2.0);
            int y=(int)(full.getHeight()*top),height=(int)(full.getHeight()*(bottom-top));
            javax.imageio.ImageIO.write(full.getSubimage(0,y,Math.min(full.getWidth(),1700),height),"png",out.resolve(name+".png").toFile());
            return null;
        });
        System.out.println("wrote "+name+".png");
    }

    private static void state(Node node,String method,boolean value) throws Exception {
        var setter=Node.class.getDeclaredMethod(method,boolean.class);
        setter.setAccessible(true);
        setter.invoke(node,value);
    }

    private static void menus(Workspace w) throws Exception {
        List<String> lines=new ArrayList<>();
        fx(() -> {
            MenuBar bar=(MenuBar)FxTestSupport.field(w,"menuBar");
            for (Menu menu:bar.getMenus()) {
                lines.add(menu.getText());
                list(menu,"    ",lines);
            }
            return null;
        });
        Files.write(out.resolve("menus.txt"),lines,StandardCharsets.UTF_8);
        System.out.println("wrote menus.txt");
    }

    private static void list(Menu menu,String indent,List<String> lines) {
        for (MenuItem item:menu.getItems()) {
            if (item instanceof SeparatorMenuItem) lines.add(indent+"--------");
            else {
                lines.add(indent+item.getText());
                if (item instanceof Menu inner) list(inner,indent+"    ",lines);
            }
        }
    }

    /** What the color strip produces at each hue, and how readable that is on the terminal background. */
    private static void customColors(Workspace w,Preferences p,String theme) throws Exception {
        List<String> lines=new ArrayList<>();
        lines.add(theme+": hue, color stored for the strip position, primary text color, contrast against the terminal background");
        int[] hues={0,15,30,45,60,90,120,150,180,210,240,270,300,330,345};
        int rowHeight=30,width=560;
        BufferedImage sheet=new BufferedImage(width,rowHeight*hues.length,BufferedImage.TYPE_INT_RGB);
        var g=sheet.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new java.awt.Font("Consolas",java.awt.Font.PLAIN,17));
        for (int i=0;i<hues.length;i++) {
            int hue=hues[i],row=i;
            String stored=fx(() -> { p.primaryHue().setValue(hue); return w.appearanceSettings().terminalPalette(); });
            java.awt.Color[] palette=fx(() -> HostPalette.colors(stored));
            int background=palette[0].getRGB()&0xffffff,primary=palette[2].getRGB()&0xffffff,bright=palette[10].getRGB()&0xffffff;
            lines.add(String.format(Locale.ROOT,"%3d  %s  #%06X  %.2f   (bright #%06X %.2f)",hue,stored,primary,
                    HostPalette.contrastRatio(primary,background),bright,HostPalette.contrastRatio(bright,background)));
            g.setColor(new java.awt.Color(Profile.parseCustomColor(stored)));
            g.fillRect(0,row*rowHeight,70,rowHeight);
            g.setColor(palette[0]);
            g.fillRect(70,row*rowHeight,width-70,rowHeight);
            g.setColor(palette[2]);
            g.drawString(String.format(Locale.ROOT,"%3d  CUSTOMER FILE 100100",hue),82,row*rowHeight+21);
            g.setColor(palette[10]);
            g.drawString("Bright 75201",370,row*rowHeight+21);
        }
        g.dispose();
        javax.imageio.ImageIO.write(sheet,"png",out.resolve("custom-colors.png").toFile());
        Files.write(out.resolve("custom-colors.txt"),lines,StandardCharsets.UTF_8);
        System.out.println("wrote custom-colors.png and custom-colors.txt");
    }

    public static void main(String[] args) throws Exception {
        out=Path.of(args.length>0 ? args[0] : "build/terminal-gallery").toAbsolutePath();
        scale=args.length>1 ? Double.parseDouble(args[1]) : 1.0;
        AppTheme theme=args.length>2 ? AppTheme.valueOf(args[2]) : AppTheme.Charcoal;
        Files.createDirectories(out);
        try (SettingsFixture fixture=new SettingsFixture("terminal-gallery",theme,"DEMOA2")) {
            Workspace w=fixture.window;
            fixture.addSampleProfiles();
            menus(w);
            Appearance saved=fx(w::appearanceSettings);
            Appearance.PaneInfo everything=new Appearance.PaneInfo(true,true,true,true,true,true,true,true,true);

            // --- pane header and footer ---
            shot(w,"header-footer-defaults-disconnected");
            fx(() -> { w.appearanceSettings(saved.withLayout(saved.outline(),everything)); return null; });
            shot(w,"header-footer-everything-on-disconnected");
            fx(() -> { w.appearanceSettings(saved); w.clickableFunctionKeys(true); w.active().connectOnStartup(); return null; });
            FxTestSupport.await(() -> w.active().connected() && w.active().screen().getScreenFields().getSize()>0,"Demo host did not connect");
            fixture.settle("Initial state did not save");
            fx(() -> { w.active().view().requestFocus(); return null; });
            shot(w,"header-footer-defaults-connected");
            fx(() -> { w.appearanceSettings(saved.withLayout(saved.outline(),everything)); return null; });
            shot(w,"header-footer-everything-on-connected");
            fx(() -> { w.appearanceSettings(saved); return null; });

            // --- selection box, over plain text and over the clickable function keys ---
            int cols=fx(() -> w.active().screen().getColumns());
            fx(() -> { w.active().view().setSelectionRange(8*cols+12,10*cols+44); return null; });
            shot(w,"selection-over-text");
            closeup(w,"selection-over-text-closeup",.33,.56);
            fx(() -> { w.active().view().setSelectionRange(19*cols+9,22*cols+40); return null; });
            shot(w,"selection-over-function-keys");
            closeup(w,"selection-over-function-keys-closeup",.76,.95);
            fx(() -> { w.active().view().resetSelection(); return null; });

            // --- terminal colors ---
            // The pane's profile follows Appearance's default terminal color for these pictures.
            fx(() -> { w.putProfile(w.active().profile().withDisplay(Profile.INHERIT_PALETTE,w.active().profile().effect())); return null; });
            Preferences p=fx(() -> { w.preferences("Appearance"); return w.tutorialPreferences(); });
            fx(() -> { p.openTopic("Appearance","Terminal colors"); return null; });
            fx(() -> { p.paletteCombo().setValue("Crimson vivid"); return null; });
            shot(w,"color-preset-crimson-vivid");
            fx(() -> { p.primaryHue().setValue(0); return null; });
            shot(w,"color-custom-red");
            closeup(w,"color-custom-red-closeup",.28,.62);
            fx(() -> { p.primaryHue().setValue(225); return null; });
            shot(w,"color-custom-blue");
            customColors(w,p,theme.name());
            fx(() -> { p.paletteCombo().setValue(Profile.DEFAULT_PALETTE); return null; });
            FxTestSupport.await(() -> !fx(p::saving),"Colors did not save");

            // --- a profile row's delete button while it is pressed ---
            Stage dialog=p.dialog();
            fx(() -> { p.select("Profiles"); p.profiles.profileListView().getSelectionModel().select(0); FxTestSupport.layout(dialog); return null; });
            boolean reachable=fx(() -> {
                for (Node node:p.profiles.profileListView().lookupAll(".list-cell")) {
                    if (!(node instanceof ListCell<?> cell) || cell.isEmpty() || cell.getIndex()!=1) continue;
                    try {
                        state(cell,"setHover",true);
                        Button delete=(Button)cell.lookup(".fish-profile-delete");
                        state(delete,"setHover",true);
                        state(delete,"setFocused",true);
                        delete.arm();
                        return true;
                    } catch (java.lang.reflect.InaccessibleObjectException e) { return false; }
                }
                return false;
            });
            if (reachable) {
                fx(() -> {
                    for (Node viewport:dialog.getScene().getRoot().lookupAll(".viewport")) viewport.setCache(false);
                    FxTestSupport.layout(dialog);
                    BufferedImage full=FxTestSupport.snapshot(dialog.getScene().getRoot(),2.0);
                    javax.imageio.ImageIO.write(full.getSubimage((int)(full.getWidth()*.21),(int)(full.getHeight()*.12),
                            (int)(full.getWidth()*.27),(int)(full.getHeight()*.24)),"png",out.resolve("profile-delete-pressed-closeup.png").toFile());
                    return null;
                });
                System.out.println("wrote profile-delete-pressed-closeup.png");
            } else System.out.println("skipped profile-delete-pressed-closeup.png (needs --add-opens javafx.graphics/javafx.scene=ALL-UNNAMED)");
            fixture.settle("Settings did not settle");
        }
        Ui.finishTestRun();
    }
}
