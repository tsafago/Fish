package fish.ui;

import javafx.stage.Stage;
import fish.model.Profile;

/** Settings > Profiles opened on one profile, the way Session > Profiles... does. Never shown by this helper. */
public final class ProfilesPage {
    public final Preferences settings;
    public final ProfilesEditor editor;

    public ProfilesPage(Workspace workspace,Profile initial) {
        workspace.preferencesDialog("Profiles");
        settings=workspace.tutorialPreferences();
        if (settings==null) throw new AssertionError("Settings belongs to another window in this fixture");
        editor=settings.profiles;
        editor.show(initial);
        if (!editor.profileListView().getSelectionModel().getSelectedItem().id().equals(initial.id()))
            throw new AssertionError("Settings > Profiles did not open on "+initial.name());
    }

    public Stage stage() { return settings.dialog(); }

    /** Leaves Settings at once; profile edits already hand their own writes to the workspace. */
    public void dispose() { settings.forceDispose(); }
}
