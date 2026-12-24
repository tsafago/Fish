package fish.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import fish.model.AppTheme;
import fish.print.PrintLayout;
import fish.print.PrintOptions;
import fish.print.ScreenDocument;
import fish.print.ScreenSnapshot;
import fish.print.WindowsSpooler;
import static fish.ui.FxTestSupport.*;

/**
 * Run by hand, never by the build: sends the demo host's customer screen through the real Windows spooler to
 * "Microsoft Print to PDF", written straight to a file. It proves the path from a pane to a Windows print job
 * without paper. It refuses every other printer, so it cannot print on a real one.
 *
 * <pre>java ... fish.ui.PrintToPdfCheck output-folder</pre>
 */
public final class PrintToPdfCheck {
    private static final String PRINTER="Microsoft Print to PDF";

    private static void pdf(WindowsSpooler spooler,ScreenDocument document,boolean landscape,Path file) throws Exception {
        Files.deleteIfExists(file);
        CompletableFuture<Integer> job=CompletableFuture.supplyAsync(() -> {
            try { return spooler.print(PRINTER,"Fish - synthetic sample",landscape,document,file); }
            catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        int pages;
        try { pages=job.get(30,TimeUnit.SECONDS); }
        catch (TimeoutException e) {
            // The driver is asking where to save instead of taking the file it was given; leaving ends that too.
            System.out.println("TIMEOUT waiting for "+PRINTER+"; nothing was written to "+file);
            Runtime.getRuntime().halt(3);
            return;
        }
        byte[] head=Files.exists(file) ? Files.readAllBytes(file) : new byte[0];
        boolean written=head.length>4 && head[0]=='%' && head[1]=='P' && head[2]=='D' && head[3]=='F';
        System.out.println((written ? "PDF " : "NOT A PDF ")+file+" pages="+pages+" bytes="+head.length);
        if (!written) throw new AssertionError("The driver did not write a PDF to "+file);
    }

    public static void main(String[] args) throws Exception {
        Path out=Path.of(args.length>0 ? args[0] : "build/print-to-pdf").toAbsolutePath();
        Files.createDirectories(out);
        WindowsSpooler spooler=new WindowsSpooler();
        List<String> printers=spooler.printers();
        System.out.println("Windows lists "+printers.size()+" printer(s); the default is "+(spooler.preferred()==null ? "not set" : "set"));
        if (!printers.contains(PRINTER)) {
            System.out.println("SKIPPED: "+PRINTER+" is not installed on this computer.");
            System.exit(0);
        }
        for (boolean landscape:new boolean[]{false,true}) {
            PrintLayout.Sheet sheet=spooler.sheet(PRINTER,landscape);
            System.out.printf("%s sheet %.1f x %.1f pt, printable %.1f x %.1f at %.1f, %.1f%n",landscape ? "landscape" : "portrait",
                    sheet.paperWidth(),sheet.paperHeight(),sheet.width(),sheet.height(),sheet.x(),sheet.y());
        }
        try (SettingsFixture fixture=new SettingsFixture("print-to-pdf",AppTheme.Charcoal,"DEMOA1","DEMOA2","DEMOA3")) {
            Workspace w=fixture.window;
            List<SessionPane> panes=fx(w::sessionPanes);
            fxRun(() -> { for (SessionPane pane:panes) pane.connectOnStartup(); });
            for (SessionPane pane:panes)
                await(() -> pane.connected() && pane.screen()!=null && pane.screen().getScreenFields().getSize()>0,"A demo pane did not connect");
            fxRun(() -> layout(w));
            List<ScreenSnapshot> all=fx(() -> panes.stream().map(pane -> pane.view().printSnapshot()).toList());
            pdf(spooler,new ScreenDocument(List.of(all.get(1)),PrintOptions.defaults()),false,out.resolve("print-default-portrait-monochrome.pdf"));
            pdf(spooler,new ScreenDocument(all,new PrintOptions(false,true,true,PrintOptions.Arrangement.AS_ARRANGED)),true,
                    out.resolve("print-all-panes-as-arranged-landscape-color.pdf"));
            pdf(spooler,new ScreenDocument(all,PrintOptions.defaults()),false,out.resolve("print-all-panes-one-per-page.pdf"));
            fixture.settle("The fixture did not settle");
        }
        Ui.shutdown();
        System.exit(0);
    }
}
