package fish;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.logging.ConsoleHandler;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Fish's rotating log file, kept so that a problem can be traced after the fact.
 * It records what Fish did and what failed. It must never be given screen contents, typed text,
 * passwords, Kerberos tickets or IBM i user names: say what happened, not what was on the screen.
 */
public final class Log {
    /** Five files of two megabytes: about ten megabytes at most, oldest dropped first. */
    public static final int FILES=5, FILE_BYTES=2*1024*1024;
    public static final String FOLDER="logs", DIRECTORY_VARIABLE="FISH_LOG_DIR";
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS",Locale.ROOT).withZone(ZoneId.systemDefault());
    private static volatile Handler file;
    /** Held here because the logging framework keeps loggers weakly and would otherwise forget the level set on this one. */
    private static Logger tree;
    private static volatile Path directory;
    private Log() {}

    /** Where the log for a data directory is kept: {@code FISH_LOG_DIR} when set, otherwise {@code logs} beside the workspace. */
    public static Path directory(Path dataDirectory) {
        String chosen=System.getenv(DIRECTORY_VARIABLE);
        return chosen==null || chosen.isBlank() ? dataDirectory.resolve(FOLDER) : Path.of(chosen.strip());
    }

    /** The folder being written to, or null when no log file is open. */
    public static Path directory() { return directory; }

    /**
     * Opens the log. A folder that cannot be written is not an error worth stopping for: Fish runs without a file.
     * Fixtures get no file unless {@code fish.log.directory} names one, so they leave nothing behind.
     */
    public static synchronized void start(Path dataDirectory,String mode) {
        if (file!=null) return;
        String override=System.getProperty("fish.log.directory");
        if (Boolean.getBoolean("fish.testMode") && override==null) return;
        Path folder=override!=null ? Path.of(override) : directory(dataDirectory);
        try {
            Files.createDirectories(folder);
            FileHandler handler=new FileHandler(folder.resolve("fish-%g.log").toString(),FILE_BYTES,FILES,true);
            handler.setEncoding("UTF-8");
            handler.setLevel(Level.ALL);
            handler.setFormatter(new Line());
            Logger root=Logger.getLogger("");
            // The console keeps saying what it said before the file existed: warnings and errors only.
            for (Handler existing:root.getHandlers())
                if (existing instanceof ConsoleHandler && existing.getLevel().intValue()<Level.WARNING.intValue()) existing.setLevel(Level.WARNING);
            root.addHandler(handler);
            tree=Logger.getLogger("fish");
            tree.setLevel(Level.FINE);
            file=handler; directory=folder;
        } catch (IOException | RuntimeException e) {
            Logger.getLogger(Log.class.getName()).log(Level.WARNING,"Fish is running without a log file: "+e.getMessage());
            return;
        }
        Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread,error) -> {
            error(Log.class,"Unhandled error on "+thread.getName(),error);
            if (previous!=null) previous.uncaughtException(thread,error);
        });
        Runtime runtime=Runtime.getRuntime();
        info(Log.class,"==== Fish "+Main.VERSION+" started ("+mode+"), Java "+Runtime.version()+", "+System.getProperty("os.name")+" "
                +System.getProperty("os.version")+" "+System.getProperty("os.arch")+", locale "+Locale.getDefault().toLanguageTag()
                +", "+runtime.availableProcessors()+" processors, "+runtime.maxMemory()/(1024*1024)+" MB heap limit, process "+ProcessHandle.current().pid());
        info(Log.class,"Data folder "+dataDirectory.toAbsolutePath().normalize()+"; log folder "+folder.toAbsolutePath().normalize()
                +"; program folder "+NativeLibrary.codeLocation(Main.class));
    }

    /** Closes the file, after which nothing more is written to it. */
    public static synchronized void stop() {
        Handler open=file;
        if (open==null) return;
        file=null; directory=null;
        Logger.getLogger("").removeHandler(open);
        open.close();
    }

    /** A step worth seeing in every log: starts, stops, connections, saves that changed something. */
    public static void info(Class<?> source,String message) { write(Level.INFO,source,message,null); }
    /** The finer grain that makes a hard problem traceable: timings, counts and which branch was taken. */
    public static void detail(Class<?> source,String message) { write(Level.FINE,source,message,null); }
    public static void warn(Class<?> source,String message) { warn(source,message,null); }
    /** Something went wrong and Fish carried on. Shown on the console as well as in the file. */
    public static void warn(Class<?> source,String message,Throwable cause) { Logger.getLogger(source.getName()).log(Level.WARNING,message,cause); }
    /** Something went wrong and an action was abandoned. */
    public static void error(Class<?> source,String message,Throwable cause) { Logger.getLogger(source.getName()).log(Level.SEVERE,message,cause); }

    /** An exception as one phrase: its kind and, when it has one, its message. */
    public static String reason(Throwable error) {
        if (error==null) return "unknown";
        String message=error.getMessage();
        return error.getClass().getSimpleName()+(message==null || message.isBlank() ? "" : ": "+message);
    }

    private static void write(Level level,Class<?> source,String message,Throwable cause) {
        if (file!=null) Logger.getLogger(source.getName()).log(level,message,cause);
    }

    /** One line per event: time, level, thread, source and message, followed by the stack trace when there is one. */
    static final class Line extends Formatter {
        @Override public String format(LogRecord record) {
            String name=record.getLoggerName();
            StringBuilder line=new StringBuilder(160).append(TIME.format(record.getInstant())).append(' ')
                    .append(level(record.getLevel())).append(" [").append(Thread.currentThread().getName()).append("] ")
                    .append(name==null ? "" : name.startsWith("fish.") ? name.substring(5) : name).append(": ")
                    .append(String.valueOf(formatMessage(record)).replace("\r","").replace("\n",System.lineSeparator()+"    ")).append(System.lineSeparator());
            if (record.getThrown()!=null) {
                StringWriter trace=new StringWriter();
                record.getThrown().printStackTrace(new PrintWriter(trace,true));
                line.append("    ").append(trace.toString().strip().replace("\r","").replace("\n",System.lineSeparator()+"    ")).append(System.lineSeparator());
            }
            return line.toString();
        }
        private static String level(Level level) {
            int value=level.intValue();
            return value>=Level.SEVERE.intValue() ? "ERROR" : value>=Level.WARNING.intValue() ? "WARN " : value>=Level.INFO.intValue() ? "INFO " : "FINE ";
        }
    }
}
