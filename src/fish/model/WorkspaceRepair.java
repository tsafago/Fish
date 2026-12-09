package fish.model;

import java.io.IOException;
import java.util.*;
import java.util.function.BiConsumer;

/**
 * Makes a damaged or incomplete workspace file readable. Whatever can be read is kept; an entry that is missing
 * or unreadable takes its default; a part that cannot be made sense of is left out, the smallest part first.
 * Only files in the current format are repaired: earlier formats carry migration rules that must not be guessed.
 */
final class WorkspaceRepair {
    record Outcome(StateStore.State state,List<String> notes) {}
    private record Stage(String part,BiConsumer<Properties,List<String>> change) {}
    private static final int ATTEMPTS=600;

    private final StateStore store;
    private final Properties defaults=StateStore.properties(StateStore.freshState());
    private final String template=defaults.getProperty("profiles");

    private WorkspaceRepair(StateStore store) { this.store=store; }

    /** The readable part of the file and what was changed to read it, or null when it is not a workspace of this format. */
    static Outcome repair(Properties original,StateStore store) {
        WorkspaceRepair repair=new WorkspaceRepair(store);
        Properties values=copy(original);
        List<String> notes=new ArrayList<>();
        String version=values.getProperty("version");
        if (version==null) {
            values.setProperty("version",StateStore.VERSION);
            notes.add("The file did not say which format it uses; it was read as the current one.");
        } else if (!StateStore.VERSION.equals(version)) return null;
        repair.structure(values,notes);
        StateStore.State state=repair.attempt(values,notes);
        if (state!=null) return new Outcome(state,List.copyOf(notes));
        List<Stage> stages=repair.stages(values);
        // One damaged part: give up only that part.
        for (Stage stage:stages) {
            Outcome outcome=repair.without(values,notes,List.of(stage));
            if (outcome!=null) return outcome;
        }
        // Several damaged parts. Giving all of them up must work; then each is given back in turn, and stays
        // given back if the file still reads. What is finally left out is only what had to be.
        List<Stage> given=new ArrayList<>(stages);
        Outcome outcome=repair.without(values,notes,given);
        if (outcome==null) return null;
        for (Stage stage:stages.reversed()) {
            List<Stage> fewer=new ArrayList<>(given);
            fewer.remove(stage);
            Outcome kept=repair.without(values,notes,fewer);
            if (kept!=null) { given=fewer; outcome=kept; }
        }
        return outcome;
    }

    /** The file read with these parts given up, or null when that is still not enough. */
    private Outcome without(Properties values,List<String> notes,List<Stage> parts) {
        Properties trial=copy(values);
        List<String> trialNotes=new ArrayList<>(notes);
        for (Stage part:parts) part.change().accept(trial,trialNotes);
        StateStore.State state=attempt(trial,trialNotes);
        return state==null ? null : new Outcome(state,List.copyOf(trialNotes));
    }

    private static Properties copy(Properties source) {
        Properties result=new Properties();
        result.putAll(source);
        return result;
    }

    /** Decodes, fixing one named entry at a time, until the file reads or an unnamed problem remains. */
    private StateStore.State attempt(Properties values,List<String> notes) {
        Set<String> fixed=new HashSet<>();
        for (int i=0;i<ATTEMPTS;i++) {
            try { return store.decodeAttempt(copy(values)); }
            catch (IOException error) {
                if (!(error.getCause() instanceof StateStore.Problem problem) || !fixed.add(problem.kind()+" "+problem.key())
                        || !fix(values,problem,notes)) return null;
            } catch (RuntimeException error) { return null; }
        }
        return null;
    }

    private boolean fix(Properties values,StateStore.Problem problem,List<String> notes) {
        String key=problem.key();
        if (problem.kind()==StateStore.Problem.Kind.UNKNOWN) {
            values.remove(key);
            notes.add("An entry Fish does not recognise was left out: "+key);
            return true;
        }
        String reason=problem.kind()==StateStore.Problem.Kind.MISSING ? "was missing" : "could not be read";
        if (key.equals("lastProfile") || key.equals("addProfile")) {
            values.setProperty(key,firstProfile(values));
            notes.add("The "+(key.equals("lastProfile") ? "last used" : "next new pane")+" profile "+reason+"; the first profile is used.");
            return true;
        }
        if (key.equals("layout")) { onePane(values,notes); return true; }
        if (defaults.containsKey(key)) {
            values.setProperty(key,defaults.getProperty(key));
            notes.add(name(key)+" "+reason+"; its default is used.");
            return true;
        }
        if (key.startsWith("profile.") && key.length()>45) {
            String id=key.substring(8,44),field=key.substring(45);
            String standard=defaults.getProperty("profile."+template+"."+field);
            if (standard==null) return false;
            String label=values.getProperty("profile."+id+".name","a profile");
            if (field.equals("name")) {
                standard="Profile "+(profileIds(values).indexOf(id)+1);
                label="a profile";
            }
            values.setProperty(key,standard);
            notes.add("In "+label+", "+profileField(field)+" "+reason+"; its default is used.");
            return true;
        }
        if (key.startsWith("savedLayout.") && key.length()>48) { dropSavedLayout(values,key.substring(12,48),notes); return true; }
        if (key.startsWith("window.")) { dropWindows(values,notes); return true; }
        if (key.startsWith("pane.") && key.length()>41) {
            String prefix=key.substring(0,42);
            values.remove(prefix+"fit"); values.remove(prefix+"zoom");
            notes.add("The saved zoom of one pane "+reason+"; that pane uses its profile's zoom.");
            return true;
        }
        if (key.startsWith("appearance.theme.")) { dropThemes(values,notes); return true; }
        if (key.startsWith("binding.") || key.startsWith("keyboard.legacy.")) {
            values.remove(key);
            notes.add("A keyboard shortcut "+reason+" and was left out: "+key.substring(key.indexOf('.')+1));
            return true;
        }
        return false;
    }

    /** Lists and references that hold the file together; entries they point at are never discarded just because the list is damaged. */
    private void structure(Properties values,List<String> notes) {
        List<String> ids=new ArrayList<>();
        boolean damaged=!values.containsKey("profiles");
        for (String text:values.getProperty("profiles","").split(",",-1)) {
            if (uuid(text) && !ids.contains(text) && hasEntries(values,"profile."+text+".")) ids.add(text);
            else if (!text.isEmpty()) damaged=true;
        }
        for (String id:entryIds(values,"profile.")) if (!ids.contains(id)) { ids.add(id); damaged=true; }
        if (ids.isEmpty()) {
            for (String key:defaults.stringPropertyNames())
                if (key.startsWith("profile.")) values.setProperty(key,defaults.getProperty(key));
            ids.add(template);
            notes.add("No profile could be read; a new one was added.");
        } else if (damaged) notes.add("The list of profiles was rebuilt from the profiles found in the file.");
        values.setProperty("profiles",String.join(",",ids));
        for (String key:List.of("lastProfile","addProfile")) {
            String value=values.getProperty(key);
            if (value!=null && !ids.contains(value)) {
                values.setProperty(key,ids.getFirst());
                notes.add("The "+(key.equals("lastProfile") ? "last used" : "next new pane")+" profile no longer exists; the first profile is used.");
            }
        }
        String layout=values.getProperty("layout");
        if (layout!=null) try {
            Layout decoded=Layout.decode(layout),repaired=decoded;
            for (Layout.Leaf leaf:decoded.leaves())
                if (!ids.contains(leaf.profile().toString())) repaired=repaired.replaceProfile(leaf.profile(),UUID.fromString(ids.getFirst()));
            if (!repaired.equals(decoded)) {
                values.setProperty("layout",repaired.encode());
                notes.add("A pane used a profile that no longer exists; it now uses the first profile.");
            }
        } catch (RuntimeException ignored) { /* Left for the layout stage. */ }
        if (values.getProperty("savedLayouts","").isBlank()) {
            List<String> saved=entryIds(values,"savedLayout.");
            if (!saved.isEmpty()) {
                values.setProperty("savedLayouts",String.join(",",saved));
                notes.add("The list of saved layouts was rebuilt from the layouts found in the file.");
            }
        }
        if (!values.containsKey("appearance.themes")) {
            int count=0;
            while (values.containsKey("appearance.theme."+count+".name")) count++;
            if (count>0) values.setProperty("appearance.themes",Integer.toString(count));
        }
        if (!values.containsKey("windows")) {
            int count=0;
            while (values.containsKey("window."+count+".layout")) count++;
            if (count>0) values.setProperty("windows",Integer.toString(count));
        }
    }

    private List<Stage> stages(Properties values) {
        List<Stage> stages=new ArrayList<>();
        stages.add(new Stage("window size",(p,notes) -> {
            p.setProperty("width",defaults.getProperty("width")); p.setProperty("height",defaults.getProperty("height"));
            notes.add("The window size could not be used; the standard size is used.");
        }));
        stages.add(new Stage("saved layout choice",(p,notes) -> {
            p.setProperty("selectedLayout",""); p.setProperty("startup.layout","");
            notes.add("The chosen saved layout could not be read; Fish restores the last session when it opens.");
        }));
        stages.add(new Stage("shortcuts",(p,notes) -> {
            if (removePrefixed(p,"binding.")+removePrefixed(p,"keyboard.legacy.")>0)
                notes.add("Keyboard shortcuts could not be read; the standard shortcuts are used.");
        }));
        stages.add(new Stage("appearance",(p,notes) -> {
            removePrefixed(p,"appearance."); removePrefixed(p,"font."); removePrefixed(p,"info.");
            for (String key:defaults.stringPropertyNames())
                if (key.startsWith("appearance.") || key.startsWith("font.") || key.startsWith("info.") || key.equals("appTheme"))
                    p.setProperty(key,defaults.getProperty(key));
            notes.add("Appearance settings could not be read; the standard appearance is used.");
        }));
        stages.add(new Stage("zoom",(p,notes) -> {
            if (removePrefixed(p,"pane.")>0) notes.add("Saved pane zoom could not be read; panes use their profile's zoom.");
        }));
        stages.add(new Stage("windows",WorkspaceRepair::dropWindows));
        stages.add(new Stage("saved layouts",(p,notes) -> {
            for (String id:entryIds(p,"savedLayout.")) dropSavedLayout(p,id,notes);
            p.setProperty("savedLayouts",""); p.setProperty("selectedLayout",""); p.setProperty("startup.layout","");
        }));
        stages.add(new Stage("layout",this::onePane));
        for (String id:profileIds(values)) stages.add(new Stage("profile "+id,(p,notes) -> resetProfile(p,id,Set.of("name","host","username"),notes)));
        for (String id:profileIds(values)) stages.add(new Stage("whole profile "+id,(p,notes) -> resetProfile(p,id,Set.of("name"),notes)));
        return stages;
    }

    private void resetProfile(Properties values,String id,Set<String> kept,List<String> notes) {
        String prefix="profile."+id+".";
        String label=values.getProperty(prefix+"name","A profile");
        // What identifies the connection is kept when it can be; everything else returns to its default.
        for (String key:defaults.stringPropertyNames()) {
            if (!key.startsWith("profile."+template+".")) continue;
            String field=key.substring(45);
            if (!kept.contains(field) || !values.containsKey(prefix+field)) values.setProperty(prefix+field,defaults.getProperty(key));
        }
        notes.add(label+" had settings that could not be read; they were returned to their defaults. "
                +(kept.size()>1 ? "Its name, address and user name were kept." : "Only its name was kept."));
    }

    private void onePane(Properties values,List<String> notes) {
        String first=firstProfile(values);
        values.setProperty("layout",new Layout.Leaf(UUID.randomUUID(),UUID.fromString(first)).encode());
        removePrefixed(values,"pane.");
        notes.add("The arrangement of panes could not be read; Fish opens with one pane.");
    }

    private static void dropWindows(Properties values,List<String> notes) {
        boolean any=removePrefixed(values,"window.")>0 || !"0".equals(values.getProperty("windows"));
        values.setProperty("windows","0");
        if (any) notes.add("Additional windows could not be read and were left out.");
    }

    private static void dropSavedLayout(Properties values,String id,List<String> notes) {
        String name=values.getProperty("savedLayout."+id+".name",id);
        removePrefixed(values,"savedLayout."+id+".");
        List<String> remaining=new ArrayList<>(List.of(values.getProperty("savedLayouts","").split(",",-1)));
        remaining.removeIf(entry -> entry.isEmpty() || entry.equalsIgnoreCase(id));
        values.setProperty("savedLayouts",String.join(",",remaining));
        for (String reference:List.of("selectedLayout","startup.layout"))
            if (id.equalsIgnoreCase(values.getProperty(reference))) values.setProperty(reference,"");
        notes.add("The saved layout \""+name+"\" could not be read and was left out.");
    }

    private static void dropThemes(Properties values,List<String> notes) {
        removePrefixed(values,"appearance.theme.");
        values.setProperty("appearance.themes","0");
        values.setProperty("appearance.selected","");
        notes.add("Custom themes could not be read and were left out.");
    }

    private static int removePrefixed(Properties values,String prefix) {
        int removed=0;
        for (String key:values.stringPropertyNames()) if (key.startsWith(prefix)) { values.remove(key); removed++; }
        return removed;
    }

    private static boolean hasEntries(Properties values,String prefix) {
        return values.stringPropertyNames().stream().anyMatch(key -> key.startsWith(prefix));
    }

    /** The identifiers that appear in entries such as {@code profile.<id>.name}, in a stable order. */
    private static List<String> entryIds(Properties values,String prefix) {
        Set<String> ids=new TreeSet<>();
        for (String key:values.stringPropertyNames()) {
            if (!key.startsWith(prefix) || key.length()<prefix.length()+37 || key.charAt(prefix.length()+36)!='.') continue;
            String id=key.substring(prefix.length(),prefix.length()+36);
            if (uuid(id)) ids.add(id);
        }
        return List.copyOf(ids);
    }

    private static List<String> profileIds(Properties values) {
        return List.of(values.getProperty("profiles","").split(",",-1));
    }

    private String firstProfile(Properties values) {
        String first=profileIds(values).getFirst();
        return uuid(first) ? first : template;
    }

    private static boolean uuid(String text) {
        if (text.length()!=36) return false;
        try { return UUID.fromString(text).toString().equalsIgnoreCase(text); }
        catch (IllegalArgumentException e) { return false; }
    }

    private static String profileField(String field) {
        return switch (field) {
            case "name" -> "the name";
            case "host" -> "the address";
            case "port" -> "the port";
            case "device" -> "the device name";
            case "username" -> "the user name";
            case "auto" -> "automatic sign-in";
            case "remember" -> "Save password";
            case "authentication" -> "the sign-in method";
            case "kerberosServer" -> "the Kerberos server";
            case "codePage" -> "the code page";
            case "theme" -> "the terminal color";
            case "effect" -> "the terminal effect";
            case "zoom" -> "the zoom";
            case "layout" -> "the saved layout";
            case "loginSource" -> "the shared login";
            default -> field;
        };
    }

    /** A short description of a top-level entry, for people who have never seen the file. */
    private static String name(String key) {
        return switch (key) {
            case "width","height" -> "The window size";
            case "appTheme" -> "The window theme";
            case "highlightActive" -> "The active-pane tint";
            case "connectOnStartup" -> "Reconnecting when Fish opens";
            case "tutorial.status" -> "The guide's progress";
            case "windows" -> "The number of additional windows";
            case "savedLayouts","selectedLayout","startup.layout" -> "A saved-layout setting";
            case "font.family","font.file" -> "The terminal font";
            default -> key.startsWith("updates.") ? "An update setting"
                    : key.startsWith("info.") ? "A pane header or footer setting"
                    : key.startsWith("appearance.") ? "An appearance setting" : "The setting "+key;
        };
    }
}
