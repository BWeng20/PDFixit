package com.bw.pdfixit.ui.template;

import com.bw.pdfixit.ui.RevealPasswordField;
import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Preferences;
import com.bw.pdfixit.template.TemplateFile;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.filechooser.FileSystemView;
import java.awt.Component;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Template files ({@link TemplateFile}) in the UI: their folder, opening them with a password, and the passwords of
 * this session. A password is never stored on disk.
 */
public final class TemplateFiles {

    /**
     * The passwords of the templates opened in this session.
     */
    private static final Map<Path, String> PASSWORDS = new HashMap<>();

    private TemplateFiles() {
    }

    /**
     * The folder of the template files: "Templates" in the folder of the program in the documents of the user. It is
     * fixed when it is first asked for, so it doesn't change with the language.
     */
    public static Path directory() {
        String dir = Preferences.getInstance().getString(Preferences.USER_PREF_TEMPLATE_DIR, null);
        if (dir != null)
            return Path.of(dir);
        Path documents = FileSystemView.getFileSystemView().getDefaultDirectory().toPath();
        Path folder = documents.resolve("PDFixit").resolve(I18n.t("template.folder"));
        Preferences.getInstance().set(Preferences.USER_PREF_TEMPLATE_DIR, folder.toString());
        return folder;
    }

    /**
     * The folder of the template files for a file chooser, created if it doesn't exist. Null if it can't be created.
     */
    static File chooserDirectory() {
        Path folder = directory();
        try {
            Files.createDirectories(folder);
            return folder.toFile();
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * The password of a template in this session, null if it has none or it wasn't opened.
     */
    public static String password(Path file) {
        return PASSWORDS.get(key(file));
    }

    /**
     * Keeps the password of a template for this session.
     *
     * @param password Null or empty if it has none.
     */
    public static void remember(Path file, String password) {
        if (password == null || password.isEmpty())
            PASSWORDS.remove(key(file));
        else
            PASSWORDS.put(key(file), password);
    }

    private static Path key(Path file) {
        return file.toAbsolutePath().normalize();
    }

    /**
     * Opens a template file. If it has a password that is not known in this session, the user is asked.
     *
     * @return Null if the user cancelled the question for the password.
     * @throws IOException If it can't be read, e.g. {@link TemplateFile.NotATemplateException}.
     */
    public static TemplateFile.Template open(Component parent, Path file) throws IOException {
        String password = password(file);
        boolean wrong = false;
        while (true) {
            try {
                TemplateFile.Template template = TemplateFile.read(file, password);
                remember(file, password);
                return template;
            } catch (InvalidPasswordException e) {
                password = askPassword(parent, I18n.t(wrong ? "template.password.wrong" : "template.password.ask",
                        file.getFileName()));
                if (password == null)
                    return null;
                wrong = true;
            }
        }
    }

    private static String askPassword(Component parent, String message) {
        JPasswordField field = new RevealPasswordField(20);
        // The field gets the focus when the dialog is shown.
        field.addAncestorListener(new javax.swing.event.AncestorListener() {
            @Override
            public void ancestorAdded(javax.swing.event.AncestorEvent event) {
                SwingUtilities.invokeLater(field::requestFocusInWindow);
            }

            @Override
            public void ancestorRemoved(javax.swing.event.AncestorEvent event) {
            }

            @Override
            public void ancestorMoved(javax.swing.event.AncestorEvent event) {
            }
        });
        int answer = JOptionPane.showConfirmDialog(parent, new Object[]{message, field},
                I18n.t("template.password.title"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        return answer == JOptionPane.OK_OPTION ? new String(field.getPassword()) : null;
    }

    /**
     * Asks for a template file in the folder of the templates.
     *
     * @return Null if the user cancelled.
     */
    public static Path choose(Component parent) {
        JFileChooser chooser = new JFileChooser(chooserDirectory());
        chooser.setFileFilter(new FileNameExtensionFilter(I18n.t("template.files"), "pdf"));
        chooser.setDialogTitle(I18n.t("template.choose"));
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION)
            return null;
        return chooser.getSelectedFile().toPath().toAbsolutePath();
    }
}
