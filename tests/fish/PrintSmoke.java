package fish.ui;

import java.awt.Font;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.tn5250j.Session5250;
import org.tn5250j.keyboard.KeyMnemonic;
import fish.Log;
import fish.demo.DemoScreens;
import fish.model.AppTheme;
import fish.model.KeyBindings;
import fish.model.KeyChord;
import fish.print.PagePainter;
import fish.security.KioskMode;
import fish.print.PrintLayout;
import fish.print.PrintLayout.Sheet;
import fish.print.PrintOptions;
import fish.print.PrintOptions.Arrangement;
import fish.print.ScreenDocument;
import fish.print.ScreenSnapshot;
import fish.print.Spooler;
import static fish.ui.FxTestSupport.*;

/**
 * Printing: where a screen goes on a sheet, that the sheet stays white and holds only what the pane displays, and
 * the Print window from its commands to the one job it sends. Every printer here is a stand-in; nothing reaches
 * Windows. With -Dfish.test.evidence=folder it also writes sample pages and pictures of the window, made from the
 * demo host's synthetic screens.
 */
public final class PrintSmoke {
    private static int checks;
    private static Path evidence;

    private static void check(boolean passed,String detail) {
        if (!passed) throw new AssertionError(detail);
        checks++;
    }

    private static boolean near(double a,double b) { return Math.abs(a-b)<1e-6; }

    // ---------------------------------------------------------------- stand-ins

    /** A printer that records the one thing Fish may do with it. */
    private static final class Recording implements Spooler {
        record Job(String printer,String name,boolean landscape,int pages,PrintOptions options,int panes) {}
        final List<Job> jobs=new ArrayList<>();
        List<String> printers=List.of("Office printer (synthetic)","Label printer (synthetic)");
        String preferred="Office printer (synthetic)";
        IOException listing,refusal;
        Sheet sheet;

        @Override public List<String> printers() throws IOException { if (listing!=null) throw listing; return printers; }
        @Override public String preferred() { return preferred; }
        @Override public Sheet sheet(String printer,boolean landscape) { return sheet!=null ? sheet : Sheet.letter(landscape); }
        @Override public synchronized int print(String printer,String job,boolean landscape,Document document) throws IOException {
            if (refusal!=null) throw refusal;
            ScreenDocument screens=(ScreenDocument)document;
            int pages=document.pages(sheet(printer,landscape));
            jobs.add(new Job(printer,job,landscape,pages,screens.options(),screens.shots().size()));
            return pages;
        }
        synchronized int sent() { return jobs.size(); }
    }

    private static final Font FACE=new Font(Font.MONOSPACED,Font.PLAIN,12);

    /** A screen with its four edges full of text, so a page shows exactly where the grid begins and ends. */
    private static ScreenSnapshot shot(String name,int rows,int cols,Rectangle2D place) {
        int cells=rows*cols;
        char[] text=new char[cells];
        Arrays.fill(text,' ');
        byte[] ink=new byte[cells],marks=new byte[cells];
        Arrays.fill(ink,(byte)2);
        for (int col=0;col<cols;col++) { text[col]='M'; text[(rows-1)*cols+col]='M'; }
        for (int row=0;row<rows;row++) { text[row*cols]='M'; text[row*cols+cols-1]='M'; }
        // Reverse video with nothing in it, an underlined field, and words in three colors.
        for (int col=10;col<30;col++) { marks[10*cols+col]=ScreenSnapshot.REVERSE; ink[10*cols+col]=4; }
        for (int col=10;col<30;col++) marks[12*cols+col]=ScreenSnapshot.UNDERLINE;
        String words="RED BLUE WHITE";
        for (int i=0;i<words.length();i++) {
            text[14*cols+10+i]=words.charAt(i);
            ink[14*cols+10+i]=(byte)(i<3 ? 4 : i<8 ? 1 : 7);
        }
        java.awt.Color[] palette=HostPalette.paper("Phosphor");
        int[] paper=new int[16];
        for (int i=0;i<16;i++) paper[i]=palette[i].getRGB()&0xffffff;
        return new ScreenSnapshot(name,rows,cols,text,ink,marks,paper,FACE,place);
    }

    private static Rectangle2D grid(PrintLayout.Block block,ScreenSnapshot shot) {
        return new Rectangle2D.Double(block.x(),block.y(),block.cellWidth()*shot.cols(),block.cellHeight()*shot.rows());
    }

    private static void inside(List<PrintLayout.Page> pages,List<ScreenSnapshot> shots,Sheet sheet,String what) {
        int placed=0;
        for (PrintLayout.Page page:pages) {
            List<Rectangle2D> seen=new ArrayList<>();
            for (PrintLayout.Block block:page.blocks()) {
                Rectangle2D grid=grid(block,shots.get(block.shot()));
                check(grid.getMinX()>=-1e-6 && grid.getMinY()>=-1e-6 && grid.getMaxX()<=sheet.width()+1e-6 && grid.getMaxY()<=sheet.height()+1e-6,
                        what+": a pane leaves the printable area "+grid);
                check(block.cellWidth()>0 && block.cellHeight()>0,what+": a pane has no size");
                for (Rectangle2D other:seen) check(!grid.intersects(other),what+": two panes overlap");
                seen.add(grid);
                placed++;
            }
        }
        check(placed==shots.size(),what+": every pane is printed exactly once");
    }

    // ---------------------------------------------------------------- where things go

    private static void geometry() {
        ScreenSnapshot normal=shot("Normal",24,80,null),wide=shot("Wide",27,132,null);
        Sheet portrait=Sheet.letter(false),landscape=Sheet.letter(true);
        check(near(portrait.x(),28.8) && near(portrait.width(),612-57.6) && near(landscape.width(),792-57.6) && near(landscape.height(),612-57.6),
                "Letter has a 0.4 inch margin either way up");
        PrintOptions plain=PrintOptions.defaults();
        check(plain.monochrome() && !plain.landscape() && !plain.center() && plain.arrangement()==Arrangement.ONE_PER_PAGE,
                "Printing starts monochrome, upright, from the top, one pane to a page");

        for (ScreenSnapshot shot:List.of(normal,wide)) for (Sheet sheet:List.of(portrait,landscape)) {
            String what=shot.cols()+" columns on "+(sheet==portrait ? "portrait" : "landscape");
            List<PrintLayout.Page> pages=PrintLayout.pages(List.of(shot),plain,sheet.width(),sheet.height());
            check(pages.size()==1 && pages.getFirst().blocks().size()==1,what+" is one page");
            inside(pages,List.of(shot),sheet,what);
            PrintLayout.Block block=pages.getFirst().blocks().getFirst();
            Rectangle2D grid=grid(block,shot);
            check(near(block.x(),0) && near(block.y(),0),what+" starts at the top left of the printable area");
            check(near(block.cellHeight(),block.cellWidth()*shot.aspect()),what+" keeps the font's proportions");
            check(near(grid.getWidth(),sheet.width()) || near(grid.getHeight(),sheet.height()) || block.cellWidth()>=9.6-1e-6,
                    what+" is as large as the sheet allows");
            List<PrintLayout.Page> centered=PrintLayout.pages(List.of(shot),new PrintOptions(true,false,true,Arrangement.ONE_PER_PAGE),sheet.width(),sheet.height());
            Rectangle2D middle=grid(centered.getFirst().blocks().getFirst(),shot);
            check(near(middle.getCenterX(),sheet.width()/2) && near(middle.getCenterY(),sheet.height()/2)
                    && near(middle.getWidth(),grid.getWidth()),what+" centers both ways at the same size");
        }
        double upright=PrintLayout.pages(List.of(normal),plain,portrait.width(),portrait.height()).getFirst().blocks().getFirst().cellWidth();
        check(near(upright,portrait.width()/80),"An 80 column screen fills the width of an upright Letter sheet");
        double wideUpright=PrintLayout.pages(List.of(wide),plain,portrait.width(),portrait.height()).getFirst().blocks().getFirst().cellWidth();
        double wideTurned=PrintLayout.pages(List.of(wide),plain,landscape.width(),landscape.height()).getFirst().blocks().getFirst().cellWidth();
        check(near(wideUpright,portrait.width()/132) && wideTurned>wideUpright*1.25,"A 132 column screen prints larger on its side");
        PrintLayout.Block poster=PrintLayout.pages(List.of(normal),plain,1500,2100).getFirst().blocks().getFirst();
        check(near(poster.cellWidth(),9.6),"Text stops growing at about 16 points however large the paper");
        check(PrintLayout.pages(List.of(),plain,500,700).isEmpty() && PrintLayout.pages(List.of(normal),plain,0,700).isEmpty(),
                "Nothing to print, or nowhere to print it, is no pages");

        List<ScreenSnapshot> two=List.of(normal,shot("Second",24,80,null));
        List<ScreenSnapshot> three=List.of(normal,shot("Second",24,80,null),shot("Third",24,80,null));
        PrintOptions several=new PrintOptions(true,false,false,Arrangement.SEVERAL_PER_PAGE);
        List<PrintLayout.Page> stacked=PrintLayout.pages(two,several,portrait.width(),portrait.height());
        check(PrintLayout.pages(three,plain,portrait.width(),portrait.height()).size()==3,"One pane per page prints three panes on three pages");
        inside(stacked,two,portrait,"Two panes sharing an upright sheet");
        check(stacked.size()==1 && near(stacked.getFirst().blocks().get(0).x(),0) && near(stacked.getFirst().blocks().get(1).x(),0)
                && stacked.getFirst().blocks().get(1).y()>stacked.getFirst().blocks().get(0).y()
                && stacked.getFirst().blocks().get(0).cellWidth()>upright*0.9,
                "Two 80 column panes share an upright sheet one above the other, almost at full size");
        List<PrintLayout.Page> turned=PrintLayout.pages(two,several,landscape.width(),landscape.height());
        inside(turned,two,landscape,"Two panes sharing a sheet on its side");
        check(turned.size()==1 && turned.getFirst().blocks().get(0).cellWidth()>=4.0,"On its side the sheet still holds both, readable");
        List<ScreenSnapshot> wides=List.of(wide,shot("Second wide",27,132,null));
        List<PrintLayout.Page> close=PrintLayout.pages(wides,several,portrait.width(),portrait.height());
        inside(close,wides,portrait,"Two wide panes sharing an upright sheet");
        check(close.size()==1 && near(close.getFirst().blocks().get(1).y(),grid(close.getFirst().blocks().get(0),wide).getHeight()+18),
                "Panes that share a sheet follow one another closely, a gap apart");
        List<ScreenSnapshot> eight=new ArrayList<>();
        for (int i=0;i<8;i++) eight.add(shot("Pane "+(i+1),24,80,null));
        List<PrintLayout.Page> overflow=PrintLayout.pages(eight,several,portrait.width(),portrait.height());
        inside(overflow,eight,portrait,"Eight panes sharing upright sheets");
        check(overflow.size()<8 && overflow.size()>1 && overflow.getFirst().blocks().size()>1,"Panes that do not fit a sheet go on to the next: "+overflow.size());
        for (PrintLayout.Page page:overflow) for (PrintLayout.Block block:page.blocks())
            check(block.cellWidth()>=4.0,"Sharing never makes text smaller than is readable");
        List<PrintLayout.Page> centeredShare=PrintLayout.pages(two,new PrintOptions(true,false,true,Arrangement.SEVERAL_PER_PAGE),portrait.width(),portrait.height());
        Rectangle2D shared=PrintLayout.used(centeredShare.getFirst(),two);
        check(near(shared.getCenterX(),portrait.width()/2) && near(shared.getCenterY(),portrait.height()/2),"Panes sharing a sheet are centered together");
        check(PrintLayout.pages(List.of(normal),several,portrait.width(),portrait.height())
                        .equals(PrintLayout.pages(List.of(normal),plain,portrait.width(),portrait.height())),
                "One pane is a page of its own whatever arrangement is asked for");

        // Three panes as the demo window has them: one on the left, two stacked on the right.
        List<ScreenSnapshot> window=List.of(shot("Left",24,80,new Rectangle2D.Double(10,40,700,800)),
                shot("Top right",24,80,new Rectangle2D.Double(730,40,700,390)),shot("Bottom right",24,80,new Rectangle2D.Double(730,450,700,390)));
        for (Sheet sheet:List.of(portrait,landscape)) {
            List<PrintLayout.Page> arranged=PrintLayout.pages(window,new PrintOptions(true,false,false,Arrangement.AS_ARRANGED),sheet.width(),sheet.height());
            inside(arranged,window,sheet,"Panes as arranged");
            check(arranged.size()==1,"As arranged is one sheet");
            List<PrintLayout.Block> blocks=arranged.getFirst().blocks();
            double scale=grid(blocks.get(0),window.get(0)).getWidth()/700;
            check(near(blocks.get(0).x(),0) && near(blocks.get(0).y(),0) && near(blocks.get(1).x(),720*scale) && near(blocks.get(1).y(),0)
                    && near(blocks.get(2).x(),720*scale) && near(blocks.get(2).y(),410*scale)
                    && near(grid(blocks.get(2),window.get(2)).getHeight(),390*scale),
                    "As arranged keeps each pane's place and size relative to the others");
            check(near(scale,Math.min(sheet.width()/1420,sheet.height()/800)),"As arranged fills the sheet in one direction");
            Rectangle2D used=PrintLayout.used(PrintLayout.pages(window,new PrintOptions(true,false,true,Arrangement.AS_ARRANGED),sheet.width(),sheet.height()).getFirst(),window);
            check(near(used.getCenterX(),sheet.width()/2) && near(used.getCenterY(),sheet.height()/2),"As arranged can be centered as a whole");
        }
        check(PrintLayout.pages(two,new PrintOptions(true,false,false,Arrangement.AS_ARRANGED),portrait.width(),portrait.height()).equals(stacked),
                "Panes with no known place in the window share the sheet in order instead");
    }

    // ---------------------------------------------------------------- what is drawn

    private static int rgb(BufferedImage image,double xPoints,double yPoints,double scale) {
        return image.getRGB((int)Math.floor(xPoints*scale),(int)Math.floor(yPoints*scale))&0xffffff;
    }

    private static void paper() {
        ScreenSnapshot normal=shot("Normal",24,80,null);
        Sheet sheet=Sheet.letter(false);
        double scale=2;
        for (boolean monochrome:new boolean[]{true,false}) {
            String what=monochrome ? "Monochrome" : "Color";
            ScreenDocument document=new ScreenDocument(List.of(normal),new PrintOptions(monochrome,false,false,Arrangement.ONE_PER_PAGE));
            check(document.pages(sheet)==1,what+" document is one page");
            BufferedImage image=document.image(sheet,0,scale);
            check(image.getWidth()==1224 && image.getHeight()==1584,what+" page is the whole sheet");
            PrintLayout.Block block=document.layout(sheet).getFirst().blocks().getFirst();
            int inked=0,dark=0,colored=0,outside=0;
            int left=(int)Math.floor(sheet.x()*scale)-1,top=(int)Math.floor(sheet.y()*scale)-1;
            int right=(int)Math.ceil((sheet.x()+sheet.width())*scale)+1,bottom=(int)Math.ceil((sheet.y()+sheet.height())*scale)+1;
            int firstInk=-1;
            for (int y=0;y<image.getHeight();y++) for (int x=0;x<image.getWidth();x++) {
                int value=image.getRGB(x,y)&0xffffff;
                if (value==0xffffff) continue;
                inked++;
                if (firstInk<0) firstInk=y;
                int r=value>>16,g=value>>8&255,b=value&255;
                if (r+g+b<384) dark++;
                if (Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))>24) colored++;
                if (x<left || y<top || x>right || y>bottom) outside++;
            }
            long area=(long)image.getWidth()*image.getHeight();
            check(inked>2000 && dark>500,what+" page has text on it");
            check(inked<area/8,what+" page is mostly bare paper, with no filled background: "+inked+" of "+area);
            check(outside==0,what+" page leaves the margins bare");
            check(monochrome==(colored==0),monochrome ? "Monochrome uses no color at all" : "Color off monochrome prints in color");
            check(firstInk>=top && firstInk<=(sheet.y()+block.cellHeight())*scale+1,what+" page begins at the top of the printable area");
            // The middle of a reverse-video run is paper; its edge is a thin line.
            double midX=sheet.x()+block.x()+20*block.cellWidth(),midY=sheet.y()+block.y()+10.5*block.cellHeight();
            check(rgb(image,midX,midY,scale)==0xffffff,what+" reverse video is not filled in");
            boolean outline=false;
            for (double dy=-1.5;dy<=1.5;dy+=0.25) outline|=rgb(image,midX,sheet.y()+block.y()+10*block.cellHeight()+dy,scale)!=0xffffff;
            check(outline,what+" reverse video keeps an outline");
            boolean underline=false;
            for (double dy=0.5;dy<1.0;dy+=0.02) underline|=rgb(image,midX,sheet.y()+block.y()+(12+dy)*block.cellHeight(),scale)!=0xffffff;
            check(underline,what+" input fields keep their underline");
        }
        for (String palette:List.of("Phosphor","Azure vivid","Crimson vivid","IBM vivid","High contrast","OLED amber","#ff0000","#ffff00","#00ffff")) {
            java.awt.Color[] colors=HostPalette.paper(palette);
            check((colors[0].getRGB()&0xffffff)==0xffffff,"The paper of "+palette+" is white");
            for (int i=1;i<16;i++) {
                int ink=PagePainter.onWhite(colors[i].getRGB()&0xffffff);
                check(PagePainter.contrastOnWhite(ink>>16,ink>>8&255,ink&255)>=4.5,palette+" color "+i+" is readable on white");
            }
        }
        check(PagePainter.onWhite(0xffffff)==0 && PagePainter.onWhite(0xb5b9bc)==0 && PagePainter.onWhite(0x000000)==0,
                "White and grey text print black");
        int yellow=PagePainter.onWhite(0xffff00);
        check(yellow!=0 && (yellow>>16)==(yellow>>8&255) && (yellow&255)==0 && PagePainter.contrastOnWhite(yellow>>16,yellow>>8&255,0)>=4.5,
                "A bright color keeps its hue and is darkened until it reads on white");
        check(PagePainter.ink(normal,14*80+10,true)==0 && PagePainter.ink(normal,14*80+10,false)!=0,"Monochrome is black; color is the pane's own");
    }

    // ---------------------------------------------------------------- the window

    private static KeyEvent key(javafx.event.EventType<KeyEvent> type,KeyCode code,boolean ctrl) {
        return new KeyEvent(type,"","",code,false,ctrl,false,false);
    }

    private static List<String> texts(List<MenuItem> items) {
        List<String> result=new ArrayList<>();
        for (MenuItem item:items) if (item.getText()!=null) result.add(item.getText());
        return result;
    }

    private static PrintDialog opened(Workspace w,String how) throws Exception {
        PrintDialog dialog=fx(w::printDialog);
        check(dialog!=null,how+" opens the print options");
        await(() -> !dialog.status.getText().startsWith("Looking"),how+": the printers were never listed");
        return dialog;
    }

    private static void close(PrintDialog dialog) throws Exception {
        fxRun(() -> dialog.cancelButton.fire());
        check(!fx(() -> dialog.stage.isShowing()),"Cancel closes the print options");
    }

    private static void write(String name,BufferedImage image) throws IOException {
        if (evidence==null) return;
        javax.imageio.ImageIO.write(image,"png",evidence.resolve(name+".png").toFile());
        System.out.println("wrote "+name+".png");
    }

    private static void picture(PrintDialog dialog,String name) throws Exception {
        if (evidence==null) return;
        fx(() -> {
            layout(dialog.stage);
            writeSnapshot(dialog.stage.getScene().getRoot(),1.0,evidence.resolve(name+".png"));
            return null;
        });
        System.out.println("wrote "+name+".png");
    }

    private static void window(AppTheme theme,Path logs) throws Exception {
        String slug=theme.name().toLowerCase(java.util.Locale.ROOT);
        try (SettingsFixture fixture=new SettingsFixture("print",theme,"DEMOA1","DEMOA2","DEMOA3")) {
            Workspace w=fixture.window;
            Recording printer=new Recording();
            fxRun(() -> { PrintDialog.forget(); w.printWith(printer); });
            List<SessionPane> panes=fx(w::sessionPanes);
            check(panes.size()==3,"The fixture has three panes");
            check(!fx(() -> w.command("Print active pane...").isEnabled()) && !fx(() -> w.command("Print all panes...").isEnabled()),
                    "With no host screen there is nothing to print");
            fxRun(() -> w.executeCommand("Print active pane..."));
            check(fx(w::printDialog)==null,"A command that is not available opens nothing");
            fxRun(() -> { for (SessionPane pane:panes) pane.connectOnStartup(); });
            for (SessionPane pane:panes)
                await(() -> pane.connected() && pane.screen()!=null && pane.screen().getScreenFields().getSize()>0,"A demo pane did not connect");
            SessionPane customers=panes.get(1);
            fxRun(() -> { w.activate(customers); layout(w); });

            // --- what a pane hands over ---
            ScreenSnapshot shown=fx(() -> customers.view().printSnapshot());
            String page=new String(shown.text());
            check(shown.rows()==24 && shown.cols()==80 && shown.name().equals(customers.profile().name()),"A snapshot is the pane's grid under its profile name");
            check(page.contains("Customer File Inquiry") && page.contains("ACME INDUSTRIES") && page.contains("F3=Exit  F4=Prompt"),
                    "A snapshot holds what the pane displays");
            // An attribute takes the cell it is written to; the text begins in the next one.
            check(page.indexOf("CUS001")==2 && page.indexOf("Customer File Inquiry")==31 && page.indexOf("ACME INDUSTRIES")==7*80+17,
                    "Text keeps its row and column: "+page.indexOf("CUS001")+" "+page.indexOf("Customer File Inquiry")+" "+page.indexOf("ACME INDUSTRIES"));
            check(shown.place()!=null && shown.place().getWidth()>100 && shown.place().getHeight()>100,"A snapshot knows where its grid is in the window");
            boolean underlined=false;
            for (int col=1;col<3;col++) underlined|=(shown.marks()[7*80+col]&ScreenSnapshot.UNDERLINE)!=0;
            check(underlined,"An input field's underline is part of the snapshot");
            check((shown.paper()[0]&0xffffff)==0xffffff,"The snapshot's paper is white under the "+theme+" theme");

            // --- the commands ---
            MenuBar bar=(MenuBar)fx(() -> w.stage().getScene().getRoot().lookup(".menu-bar"));
            Menu panesMenu=bar.getMenus().stream().filter(menu -> menu.getText().equals("Panes")).findFirst().orElseThrow();
            List<String> names=texts(panesMenu.getItems());
            check(names.contains("Print active pane...") && names.contains("Print all panes...")
                    && names.indexOf("Print all panes...")==names.indexOf("Print active pane...")+1,"Panes has Print active pane and Print all panes: "+names);
            check(fx(() -> w.command("Print active pane...").primaryShortcut()).equals(KeyChord.parse("ctrl P").label()),"Ctrl+P is the default for Print active pane");
            check(KeyBindings.effective(Map.of("Zoom in","ctrl P")).get(KeyChord.parse("ctrl P")).equals("Zoom in"),
                    "A person's own Ctrl+P keeps its meaning; the new default gives way");
            ContextMenu context=fx(() -> w.clipboardMenu(panes.get(2)));
            List<String> offered=texts(context.getItems());
            check(offered.indexOf("Print...")==offered.indexOf("Paste")+1 && fx(w::active)==panes.get(2),"A pane's own menu has Print after Paste, for that pane: "+offered);
            fxRun(() -> w.activate(customers));

            AppShortcuts shortcuts=(AppShortcuts)field(w,"shortcuts");
            check(!fx(() -> shortcuts.dispatchKey(new TextField(),key(KeyEvent.KEY_PRESSED,KeyCode.P,true))) && fx(w::printDialog)==null,
                    "Ctrl+P in a text field is left to the field");
            check(fx(() -> shortcuts.dispatchKey(customers.view(),key(KeyEvent.KEY_PRESSED,KeyCode.P,true))),"Ctrl+P in the terminal is Fish's");
            fxRun(() -> shortcuts.dispatchKey(customers.view(),key(KeyEvent.KEY_RELEASED,KeyCode.P,true)));
            PrintDialog dialog=opened(w,"Ctrl+P");
            check(printer.sent()==0,"Opening the options prints nothing");
            fx(() -> {
                check(dialog.printer.getItems().equals(printer.printers) && dialog.printer.getValue().equals(printer.preferred),
                        "The printers are the ones Windows lists, starting on its default");
                check(dialog.scope.getValue().equals("Active pane") && dialog.scope.getItems().equals(List.of("Active pane","All panes (3)")),
                        "Ctrl+P is for the active pane, with all panes on offer");
                check(dialog.monochrome.isSelected() && !dialog.landscape.isSelected() && !dialog.center.isSelected(),
                        "Monochrome is on; landscape and centering are off");
                check(dialog.arrangement.isDisabled() && dialog.arrangement.getValue()==Arrangement.ONE_PER_PAGE,
                        "Arrangement has nothing to arrange with one pane");
                check(dialog.options().equals(PrintOptions.defaults()) && dialog.pages()==1 && dialog.shots().size()==1
                        && dialog.shots().getFirst().name().equals(customers.profile().name()),"The default job is the active pane on one plain page");
                check(!dialog.printButton.isDisabled() && dialog.printButton.isDefaultButton() && dialog.pageLabel.getText().equals("1 page"),"Print is ready");
                return null;
            });
            picture(dialog,"print-dialog-active-pane-"+slug);
            close(dialog);
            check(printer.sent()==0,"Cancel sends nothing");

            // --- one job, as chosen ---
            fxRun(() -> w.executeCommand("Print active pane..."));
            PrintDialog first=opened(w,"Panes > Print active pane");
            fxRun(() -> first.printButton.fire());
            await(() -> printer.sent()==1 && !first.sending(),"The job was never sent");
            Recording.Job job=printer.jobs.getFirst();
            check(job.printer().equals(printer.preferred) && job.name().equals("Fish - "+customers.profile().name()) && !job.landscape()
                    && job.pages()==1 && job.panes()==1 && job.options().equals(PrintOptions.defaults()),"Print sends the one job that was shown: "+job);
            check(!fx(() -> first.stage.isShowing()),"The options close once the job is sent");

            fxRun(() -> w.executeCommand("Print all panes..."));
            PrintDialog every=opened(w,"Panes > Print all panes");
            fx(() -> {
                check(every.scope.getValue().equals("All panes (3)") && every.shots().size()==3,"Print all panes starts on all panes");
                check(!every.arrangement.isDisabled() && every.arrangement.getValue()==Arrangement.ONE_PER_PAGE && every.pages()==3,
                        "All panes print one to a page until told otherwise");
                check(every.pageLabel.getText().equals("Page 1 of 3"),"The preview pages through the job");
                every.arrangement.setValue(Arrangement.SEVERAL_PER_PAGE);
                check(every.pages()<3 && every.options().arrangement()==Arrangement.SEVERAL_PER_PAGE,"Several per page needs fewer sheets");
                every.arrangement.setValue(Arrangement.AS_ARRANGED);
                check(every.pages()==1,"As arranged is one sheet");
                every.landscape.setSelected(true);
                every.center.setSelected(true);
                every.monochrome.setSelected(false);
                every.printer.setValue("Label printer (synthetic)");
                check(every.options().equals(new PrintOptions(false,true,true,Arrangement.AS_ARRANGED)),"The options are what the controls say");
                every.scope.setValue("Active pane");
                check(every.arrangement.isDisabled() && every.options().arrangement()==Arrangement.ONE_PER_PAGE && every.pages()==1,
                        "Back on one pane the arrangement no longer applies");
                every.scope.setValue("All panes (3)");
                check(!every.arrangement.isDisabled() && every.arrangement.getValue()==Arrangement.AS_ARRANGED,"and returns with all panes");
                return null;
            });
            picture(every,"print-dialog-all-panes-as-arranged-"+slug);
            write("print-all-panes-as-arranged-landscape-color",fx(() -> every.document().image(Sheet.letter(true),0,150/72.0)));
            fxRun(() -> every.printButton.fire());
            await(() -> printer.sent()==2 && !every.sending(),"The second job was never sent");
            Recording.Job second=printer.jobs.get(1);
            check(second.printer().equals("Label printer (synthetic)") && second.name().equals("Fish - 3 panes") && second.landscape()
                    && second.pages()==1 && second.panes()==3 && second.options().equals(new PrintOptions(false,true,true,Arrangement.AS_ARRANGED)),
                    "The job carries the printer, orientation, arrangement and color that were chosen: "+second);

            fxRun(() -> w.executeCommand("Print all panes..."));
            PrintDialog again=opened(w,"Print again");
            fx(() -> {
                check(again.printer.getValue().equals("Label printer (synthetic)") && again.landscape.isSelected() && again.center.isSelected()
                        && !again.monochrome.isSelected() && again.arrangement.getValue()==Arrangement.AS_ARRANGED,
                        "While Fish stays open the last choices are offered again");
                return null;
            });
            // --- a printer that refuses, and a job stopped at the printer ---
            printer.refusal=new IOException("out of paper (synthetic)");
            fxRun(() -> again.printButton.fire());
            await(() -> again.status.getText().startsWith("Not printed"),"A refused job was not reported");
            check(fx(() -> again.status.getText()).equals("Not printed: out of paper (synthetic).") && fx(() -> again.stage.getScene()!=null && !again.printButton.isDisabled())
                    && printer.sent()==2,"A refusal is said in the window, which stays ready to try again");
            printer.refusal=new Spooler.Cancelled();
            fxRun(() -> again.printButton.fire());
            await(() -> again.status.getText().startsWith("Printing was cancelled"),"A job stopped at the printer was not reported");
            check(printer.sent()==2 && !fx(() -> again.printButton.isDisabled()),"A cancelled job sends nothing and can be tried again");
            printer.refusal=null;
            close(again);
            fxRun(PrintDialog::forget);

            // --- no printer at all ---
            printer.printers=List.of();
            printer.preferred=null;
            fxRun(() -> w.executeCommand("Print active pane..."));
            PrintDialog none=opened(w,"Print with no printer");
            check(fx(() -> none.printButton.isDisabled() && none.printer.isDisabled()) && fx(() -> none.status.getText()).startsWith("No printer is set up in Windows"),
                    "With no printer Print is unavailable and the window says why");
            picture(none,"print-dialog-no-printer-"+slug);
            fxRun(() -> none.printButton.fire());
            check(printer.sent()==2,"Print does nothing without a printer");
            close(none);
            printer.listing=new IOException("the spooler service is not running (synthetic)");
            fxRun(() -> w.executeCommand("Print active pane..."));
            PrintDialog broken=opened(w,"Print with no spooler");
            check(fx(() -> broken.printButton.isDisabled()) && fx(() -> broken.status.getText()).contains("could not list its printers")
                    && fx(() -> broken.status.getText()).contains("spooler service is not running"),"A spooler that cannot be asked is reported, not hidden");
            close(broken);
            printer.listing=null;
            printer.printers=List.of("Office printer (synthetic)");
            printer.preferred="Office printer (synthetic)";

            // --- the printer's own paper ---
            printer.sheet=new Sheet(595,842,36,36,523,770);
            fxRun(() -> w.executeCommand("Print active pane..."));
            PrintDialog a4=opened(w,"Print on other paper");
            await(() -> near(a4.document().layout(printer.sheet).getFirst().blocks().getFirst().cellWidth(),523/80.0)
                    && Math.abs(((javafx.scene.layout.Region)field(a4,"sheetFace")).getPrefHeight()/((javafx.scene.layout.Region)field(a4,"sheetFace")).getPrefWidth()-842/595.0)<0.01,
                    "The preview did not take up the printer's paper");
            close(a4);
            printer.sheet=null;

            // --- only what is displayed ---
            SessionPane orders=panes.get(2);
            fx(() -> {
                w.activate(orders);
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                Session5250 recording=new Session5250("Synthetic print","37",bytes,orders::problem);
                setField(orders,"core",recording);
                ByteArrayOutputStream screen=new ByteArrayOutputStream();
                DemoScreens.command(screen,4,0x40,4,0x11,0,8);
                DemoScreens.at(screen,1,2,0x22,"SIGN ON (SYNTHETIC)");
                DemoScreens.at(screen,3,2,0x20,"Shown . . . :");
                DemoScreens.field(screen,3,20,10,0x40,0x24);
                DemoScreens.at(screen,4,2,0x20,"Hidden  . . :");
                DemoScreens.field(screen,4,20,10,0x40,0x27);
                DemoScreens.at(screen,6,2,0x27,"NEVERSHOWN");
                DemoScreens.at(screen,8,2,0x21,"REVERSED");
                DemoScreens.command(screen,4,0x42,0,0);
                recording.accept(DemoScreens.gds(3,screen.toByteArray()));
                check(orders.paste("VISIBLE"),"Text could not be entered into the displayed field");
                orders.send(KeyMnemonic.TAB);
                check(orders.paste("ZQXJKW"),"Text could not be entered into the hidden field");
                String raw=new String(orders.screen().getCharacters());
                check(raw.contains("VISIBLE") && raw.contains("ZQXJKW") && raw.contains("NEVERSHOWN"),"The fixture's hidden text is in the host screen");
                ScreenSnapshot secret=orders.view().printSnapshot();
                String printed=new String(secret.text());
                check(printed.contains("SIGN ON (SYNTHETIC)") && printed.contains("VISIBLE") && printed.contains("REVERSED"),"Displayed text is printed");
                check(!printed.contains("ZQXJKW") && !printed.contains("NEVERSHOWN"),"Non-display fields and text are never part of a print");
                int reversed=printed.indexOf("REVERSED");
                check((secret.marks()[reversed]&ScreenSnapshot.REVERSE)!=0 && (secret.marks()[printed.indexOf("SIGN ON")]&ScreenSnapshot.REVERSE)==0,
                        "Reverse video is marked, to be outlined rather than filled");
                BufferedImage image=new ScreenDocument(List.of(secret),PrintOptions.defaults()).image(Sheet.letter(false),0,2);
                int inked=0;
                for (int y=0;y<image.getHeight();y++) for (int x=0;x<image.getWidth();x++) if ((image.getRGB(x,y)&0xffffff)!=0xffffff) inked++;
                check(inked>300 && inked<(long)image.getWidth()*image.getHeight()/20,"A reverse-video area prints as text in an outline, on white: "+inked);
                // Reverse video runs on from the word to the end of the screen here; inside it the paper is bare.
                PrintLayout.Block block=new ScreenDocument(List.of(secret),PrintOptions.defaults()).layout(Sheet.letter(false)).getFirst().blocks().getFirst();
                for (int row=12;row<20;row++) for (int col=20;col<60;col+=13)
                    check(rgb(image,28.8+(col+0.5)*block.cellWidth(),28.8+(row+0.5)*block.cellHeight(),2)==0xffffff
                            && rgb(image,28.8+(col+0.5)*block.cellWidth(),28.8+row*block.cellHeight(),2)==0xffffff,
                            "A reverse-video area that spans rows has no lines or fill inside it");
                if (evidence!=null && theme==AppTheme.Charcoal)
                    write("print-reverse-video-and-hidden-field",new ScreenDocument(List.of(secret),PrintOptions.defaults()).image(Sheet.letter(false),0,150/72.0));
                return null;
            });
            fxRun(() -> w.executeCommand("Print active pane..."));
            PrintDialog hidden=opened(w,"Print a screen with a hidden field");
            fxRun(() -> hidden.printButton.fire());
            await(() -> printer.sent()==3 && !hidden.sending(),"The third job was never sent");

            // --- kiosk mode has no printing ---
            KioskMode.setTestOverride(true);
            try {
                fxRun(() -> { w.refreshActions(); w.print(customers,false); w.executeCommand("Print active pane..."); });
                check(fx(w::printDialog)==hidden && !fx(() -> hidden.stage.isShowing()),"Kiosk mode opens no print options");
                check(!fx(() -> w.command("Print active pane...").isEnabled()) && !fx(() -> w.command("Print all panes...").isEnabled()),
                        "The print commands are unavailable in kiosk mode");
                check(!texts(fx(() -> w.clipboardMenu(customers)).getItems()).contains("Print..."),"A kiosk pane's menu has no Print");
                fxRun(() -> { shortcuts.dispatchKey(customers.view(),key(KeyEvent.KEY_PRESSED,KeyCode.P,true));
                    shortcuts.dispatchKey(customers.view(),key(KeyEvent.KEY_RELEASED,KeyCode.P,true)); });
                check(fx(w::printDialog)==hidden && printer.sent()==3,"Ctrl+P does nothing in kiosk mode");
            } finally {
                KioskMode.setTestOverride(null);
                fxRun(w::refreshActions);
            }

            if (evidence!=null && theme==AppTheme.Charcoal) samples(w,panes,customers);
            fixture.settle("The print fixture did not settle");
        }
        String log=logText(logs);
        check(log.contains("Printed 1 pane on 1 page (One pane per page, monochrome, portrait) to Office printer (synthetic)")
                && log.contains("Printed 3 panes on 1 page (As arranged in Fish, color, landscape) to Label printer (synthetic)")
                && log.contains("Print failed on Label printer (synthetic)") && log.contains("Print cancelled before anything was sent"),
                "The log says that something was printed, how, and where:\n"+log);
        for (String content:List.of("ACME INDUSTRIES","Customer File Inquiry","VISIBLE","ZQXJKW","NEVERSHOWN","SIGN ON"))
            check(!log.contains(content),"Screen contents reached the log file: "+content);
    }

    /** Sample pages at 150 dots per inch from the demo host's synthetic screens. */
    private static void samples(Workspace w,List<SessionPane> panes,SessionPane customers) throws Exception {
        double scale=150/72.0;
        // The window the samples were taken from, to set beside them.
        fx(() -> { layout(w); writeSnapshot(w.stage().getScene().getRoot(),1.0,evidence.resolve("fish-window-three-panes.png")); return null; });
        ScreenSnapshot list=fx(() -> customers.view().printSnapshot());
        Sheet portrait=Sheet.letter(false),landscape=Sheet.letter(true);
        write("print-default-portrait-monochrome",new ScreenDocument(List.of(list),PrintOptions.defaults()).image(portrait,0,scale));
        write("print-centered",new ScreenDocument(List.of(list),new PrintOptions(true,false,true,Arrangement.ONE_PER_PAGE)).image(portrait,0,scale));
        write("print-landscape",new ScreenDocument(List.of(list),new PrintOptions(true,true,false,Arrangement.ONE_PER_PAGE)).image(landscape,0,scale));
        write("print-color",new ScreenDocument(List.of(list),new PrintOptions(false,false,false,Arrangement.ONE_PER_PAGE)).image(portrait,0,scale));
        List<ScreenSnapshot> all=fx(() -> panes.stream().limit(2).map(pane -> pane.view().printSnapshot()).toList());
        ScreenDocument several=new ScreenDocument(all,new PrintOptions(true,false,false,Arrangement.SEVERAL_PER_PAGE));
        check(several.pages(portrait)==1,"The sample of two panes on a sheet is one page");
        write("print-several-per-page",several.image(portrait,0,scale));
        // The demo host answers F5 with its 27x132 screen.
        fxRun(() -> { w.activate(customers); customers.send(KeyMnemonic.PF5); });
        await(() -> customers.screen().getColumns()==132,"The demo host did not switch to 132 columns");
        fxRun(() -> layout(w));
        ScreenSnapshot wide=fx(() -> customers.view().printSnapshot());
        check(wide.rows()==27 && wide.cols()==132,"A 132 column pane is captured at its own size");
        write("print-132-columns-portrait",new ScreenDocument(List.of(wide),PrintOptions.defaults()).image(portrait,0,scale));
        write("print-132-columns-landscape",new ScreenDocument(List.of(wide),new PrintOptions(true,true,false,Arrangement.ONE_PER_PAGE)).image(landscape,0,scale));
    }

    private static String logText(Path folder) throws Exception {
        StringBuilder all=new StringBuilder();
        try (var files=Files.list(folder)) {
            for (Path file:files.filter(p -> p.getFileName().toString().matches("fish-\\d\\.log")).sorted().toList())
                all.append(Files.readString(file,StandardCharsets.UTF_8));
        }
        return all.toString();
    }

    public static void main(String[] args) throws Exception {
        String wanted=System.getProperty("fish.test.evidence","");
        if (!wanted.isBlank()) { evidence=Path.of(wanted).toAbsolutePath(); Files.createDirectories(evidence); }
        Path scratch=Files.createTempDirectory(Path.of("build"),"print-");
        Path logs=scratch.resolve("logs");
        try {
            check(Spooler.system().printers().isEmpty(),"Fixture runs have no printers of their own and never ask Windows");
            geometry();
            paper();
            System.setProperty("fish.log.directory",logs.toString());
            Log.start(scratch,"fixture");
            window(AppTheme.Charcoal,logs);
            if (evidence!=null) {
                // The same window on the light theme, for the record; its checks ran above.
                Log.stop();
                Path second=scratch.resolve("logs-paper");
                System.setProperty("fish.log.directory",second.toString());
                Log.start(scratch,"fixture");
                window(AppTheme.Paper,second);
            }
            System.out.println("PrintSmoke: layout, paper, snapshot, commands, options and jobs verified: "+checks+" checks");
        } finally {
            Log.stop();
            Ui.shutdown();
            try { deleteTree(scratch); } catch (IOException ignored) {}
        }
        System.exit(0);
    }
}
