package fish.print;

/**
 * How a screen goes on paper. The defaults are a plain page: black on white, upright, from the top of the sheet,
 * one pane to a page.
 */
public record PrintOptions(boolean monochrome,boolean landscape,boolean center,Arrangement arrangement) {
    /** How several panes share paper. One pane is always a page of its own. */
    public enum Arrangement {
        ONE_PER_PAGE("One pane per page"),
        /** As many as fit on a sheet at a readable size, one after another. */
        SEVERAL_PER_PAGE("Several panes per page"),
        /** One sheet, each pane where it is in the Fish window. */
        AS_ARRANGED("As arranged in Fish");
        private final String label;
        Arrangement(String label) { this.label=label; }
        @Override public String toString() { return label; }
    }
    public PrintOptions { java.util.Objects.requireNonNull(arrangement); }
    public static PrintOptions defaults() { return new PrintOptions(true,false,false,Arrangement.ONE_PER_PAGE); }
}
