package fish.print;

import java.awt.Graphics2D;
import java.io.IOException;
import java.util.List;

/** The printers Windows has, and the one way a page reaches them. Fixtures use a stand-in; see {@link #system()}. */
public interface Spooler {
    /** Something to print, laid out for whatever sheet the printer holds. */
    interface Document {
        int pages(PrintLayout.Sheet sheet);
        /** {@code g} is in points with its origin at the top left corner of the printable area. */
        void draw(Graphics2D g,int page,PrintLayout.Sheet sheet);
    }
    /** The person, or the printer's own window, stopped the job. Nothing was printed. */
    final class Cancelled extends IOException {
        public Cancelled() { super("Printing was cancelled."); }
    }

    /** Names of the printers set up in Windows, in the order Windows gives them. */
    List<String> printers() throws IOException;
    /** The printer Windows uses by default, or null. */
    String preferred() throws IOException;
    /** The paper a printer holds and what it can print on, with Fish's margin. */
    PrintLayout.Sheet sheet(String printer,boolean landscape) throws IOException;
    /** Sends the job and returns how many pages it had. */
    int print(String printer,String job,boolean landscape,Document document) throws IOException;

    /** The real printers, except in fixture runs (-Dfish.testMode=true), which have none and never reach Windows. */
    static Spooler system() { return Boolean.getBoolean("fish.testMode") ? none() : new WindowsSpooler(); }

    static Spooler none() {
        return new Spooler() {
            @Override public List<String> printers() { return List.of(); }
            @Override public String preferred() { return null; }
            @Override public PrintLayout.Sheet sheet(String printer,boolean landscape) { return PrintLayout.Sheet.letter(landscape); }
            @Override public int print(String printer,String job,boolean landscape,Document document) throws IOException {
                throw new IOException("there is no printer");
            }
        };
    }
}
