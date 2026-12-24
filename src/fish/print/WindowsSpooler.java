package fish.print;

import java.awt.Graphics2D;
import java.awt.print.Book;
import java.awt.print.PageFormat;
import java.awt.print.Paper;
import java.awt.print.Printable;
import java.awt.print.PrinterAbortException;
import java.awt.print.PrinterException;
import java.awt.print.PrinterJob;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.print.DocFlavor;
import javax.print.PrintService;
import javax.print.PrintServiceLookup;
import javax.print.attribute.HashPrintRequestAttributeSet;
import javax.print.attribute.PrintRequestAttributeSet;
import javax.print.attribute.standard.Destination;

/**
 * Printing through Windows: its printers, their drivers and its spooler. Text is sent as text, so the printer
 * draws it at its own resolution. No printer setting is read or changed beyond the paper it reports.
 *
 * Landscape is Java's: the page is drawn turned on the printer's upright sheet, which on paper is landscape.
 * A driver that writes a document instead (Microsoft Print to PDF) therefore produces an upright page with the
 * screen turned on it; asking the driver for landscape as well changes nothing there.
 */
public final class WindowsSpooler implements Spooler {
    private static PrintService[] services() {
        return PrintServiceLookup.lookupPrintServices(DocFlavor.SERVICE_FORMATTED.PRINTABLE,null);
    }

    @Override public List<String> printers() {
        List<String> names=new ArrayList<>();
        for (PrintService service:services()) names.add(service.getName());
        return names;
    }

    @Override public String preferred() {
        PrintService service=PrintServiceLookup.lookupDefaultPrintService();
        return service==null ? null : service.getName();
    }

    private static PrinterJob job(String printer) throws IOException {
        for (PrintService service:services()) {
            if (!service.getName().equals(printer)) continue;
            PrinterJob job=PrinterJob.getPrinterJob();
            try { job.setPrintService(service); }
            catch (PrinterException e) { throw new IOException(reason(e),e); }
            return job;
        }
        throw new IOException("Windows no longer lists the printer "+printer);
    }

    /** The printer's own paper, turned if asked, with Fish's margin widened to whatever the printer cannot reach. */
    private static PageFormat format(PrinterJob job,boolean landscape) {
        PageFormat format=job.defaultPage();
        format.setOrientation(landscape ? PageFormat.LANDSCAPE : PageFormat.PORTRAIT);
        Paper paper=format.getPaper();
        double margin=PrintLayout.Sheet.MARGIN;
        paper.setImageableArea(margin,margin,paper.getWidth()-2*margin,paper.getHeight()-2*margin);
        format.setPaper(paper);
        return job.validatePage(format);
    }

    private static PrintLayout.Sheet sheet(PageFormat format) {
        return new PrintLayout.Sheet(format.getWidth(),format.getHeight(),format.getImageableX(),format.getImageableY(),
                format.getImageableWidth(),format.getImageableHeight());
    }

    @Override public PrintLayout.Sheet sheet(String printer,boolean landscape) throws IOException {
        return sheet(format(job(printer),landscape));
    }

    @Override public int print(String printer,String name,boolean landscape,Document document) throws IOException {
        return print(printer,name,landscape,document,null);
    }

    /**
     * With {@code file}, the driver is told where to write instead of asking: how a printer that prints to a file,
     * such as Microsoft Print to PDF, is used without its Save As window.
     */
    public int print(String printer,String name,boolean landscape,Document document,Path file) throws IOException {
        PrinterJob job=job(printer);
        job.setJobName(name);
        PageFormat format=format(job,landscape);
        PrintLayout.Sheet sheet=sheet(format);
        int pages=document.pages(sheet);
        if (pages<1) throw new IOException("there is nothing to print");
        Printable printable=(graphics,page,index) -> {
            if (index>=pages) return Printable.NO_SUCH_PAGE;
            Graphics2D g=(Graphics2D)graphics.create();
            try {
                g.translate(page.getImageableX(),page.getImageableY());
                document.draw(g,index,sheet);
            } finally { g.dispose(); }
            return Printable.PAGE_EXISTS;
        };
        Book book=new Book();
        book.append(printable,format,pages);
        job.setPageable(book);
        try {
            if (file==null) job.print();
            else {
                PrintRequestAttributeSet attributes=new HashPrintRequestAttributeSet();
                attributes.add(new Destination(file.toAbsolutePath().toUri()));
                job.print(attributes);
            }
        } catch (PrinterAbortException e) {
            throw new Cancelled();
        } catch (PrinterException e) {
            throw new IOException(reason(e),e);
        }
        return pages;
    }

    private static String reason(PrinterException e) {
        return e.getMessage()==null || e.getMessage().isBlank() ? "the printer or its driver refused the job" : e.getMessage();
    }
}
