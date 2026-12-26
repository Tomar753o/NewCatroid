/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * An additional term exception under section 7 of the GNU Affero
 * General Public License, version 3, is available at
 * http://developer.catrobat.org/license_additional_term
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.catrobat.catroid.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import org.catrobat.catroid.ProjectManager;
import org.catrobat.catroid.R;
import org.catrobat.catroid.stage.StageActivity;
import org.catrobat.catroid.utils.compiler.BytecodeProjectSaver;
import org.catrobat.catroid.utils.compiler.BytecodeXmlProjectLoader;
import org.catrobat.catroid.utils.compiler.CompiledProgram;
import org.catrobat.catroid.utils.compiler.ProjectCompiler;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** A small on-device UI for compiling and running a NewCatroid XML project. */
public class BytecodeCompilerActivity extends AppCompatActivity {
    private static final int REQUEST_OPEN_PROJECT = 1001;
    private static final int REQUEST_SAVE_PROJECT = 1002;
    private static final String PROJECT_CACHE_NAME = "bytecode_xml_project";
    private static final String COMPILED_FILE_NAME = "compiled-project.catrobat";

    private Button chooseButton;
    private Button compileButton;
    private Button saveButton;
    private Button runButton;
    private TextView statusView;
    private TextView outputView;
    private ProgressBar progressBar;

    private File projectDirectory;
    private String xml;
    private String bytecodeText = "";
    private boolean compiled;
    private boolean busy;
    private List<CompiledProgram> programs = Collections.emptyList();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_bytecode_compiler);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.bytecode_compiler_title);
        }

        chooseButton = findViewById(R.id.bytecode_compiler_choose);
        compileButton = findViewById(R.id.bytecode_compiler_compile);
        saveButton = findViewById(R.id.bytecode_compiler_save);
        runButton = findViewById(R.id.bytecode_compiler_run);
        statusView = findViewById(R.id.bytecode_compiler_status);
        outputView = findViewById(R.id.bytecode_compiler_output);
        progressBar = findViewById(R.id.bytecode_compiler_progress);

        chooseButton.setOnClickListener(view -> openFilePicker());
        compileButton.setOnClickListener(view -> compileSelectedXml());
        saveButton.setOnClickListener(view -> openSaveFilePicker());
        runButton.setOnClickListener(view -> runProject());
        updateButtons();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_OPEN_PROJECT);
        } catch (final Exception error) {
            showError(R.string.bytecode_compiler_load_error, error);
        }
    }

    private void openSaveFilePicker() {
        if (busy || !compiled || projectDirectory == null) {
            return;
        }

        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // .catrobat is a ZIP container with a project-specific extension.
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_TITLE, COMPILED_FILE_NAME);
        try {
            startActivityForResult(intent, REQUEST_SAVE_PROJECT);
        } catch (final Exception error) {
            showError(R.string.bytecode_compiler_save_error, error);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_OPEN_PROJECT && resultCode == Activity.RESULT_OK
                && data != null && data.getData() != null) {
            loadSelectedProject(data.getData());
        } else if (requestCode == REQUEST_SAVE_PROJECT && resultCode == Activity.RESULT_OK
                && data != null && data.getData() != null) {
            saveCompiledProject(data.getData());
        }
    }

    private void loadSelectedProject(Uri uri) {
        if (busy) {
            return;
        }

        projectDirectory = null;
        xml = null;
        bytecodeText = "";
        compiled = false;
        programs = Collections.emptyList();
        outputView.setText("");
        setBusy(true);
        statusView.setText(R.string.bytecode_compiler_loading);

        new Thread(() -> {
            // Keep each selection independent: ProjectManager may still reference the previous
            // project directory while the user is choosing another XML file.
            File directory = new File(getCacheDir(), PROJECT_CACHE_NAME + "_" + UUID.randomUUID());
            try {
                if (!directory.mkdirs() && !directory.isDirectory()) {
                    throw new IOException("Cannot create project cache directory");
                }

                InputStream input = getContentResolver().openInputStream(uri);
                if (input == null) {
                    throw new IOException("Cannot open selected file");
                }
                final BytecodeXmlProjectLoader.SelectedProject selected;
                try (InputStream closeableInput = input) {
                    selected = BytecodeXmlProjectLoader.load(closeableInput, directory);
                }

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    projectDirectory = selected.getDirectory();
                    xml = selected.getXml();
                    statusView.setText(R.string.bytecode_compiler_loaded);
                    setBusy(false);
                    compileSelectedXml();
                });
            } catch (final Exception error) {
                deleteQuietly(directory);
                showError(R.string.bytecode_compiler_load_error, error);
            }
        }).start();
    }

    private void compileSelectedXml() {
        if (xml == null || busy) {
            return;
        }

        final String sourceXml = xml;
        bytecodeText = "";
        compiled = false;
        programs = Collections.emptyList();
        outputView.setText("");
        setBusy(true);
        statusView.setText(R.string.bytecode_compiler_compiling);

        new Thread(() -> {
            try {
                final List<CompiledProgram> result = new ProjectCompiler().compileXml(sourceXml);
                final String formattedOutput = formatPrograms(result);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    programs = result;
                    bytecodeText = formattedOutput;
                    compiled = true;
                    outputView.setText(formattedOutput);
                    statusView.setText(getString(R.string.bytecode_compiler_compiled, result.size()));
                    setBusy(false);
                });
            } catch (final Exception error) {
                showError(R.string.bytecode_compiler_compile_error, error);
            }
        }).start();
    }

    private String formatPrograms(List<CompiledProgram> result) {
        if (result.isEmpty()) {
            return getString(R.string.bytecode_compiler_no_scripts);
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < result.size(); i++) {
            if (i > 0) {
                builder.append("\n\n");
            }
            builder.append(getString(R.string.bytecode_compiler_program_number, i + 1))
                    .append('\n')
                    .append(result.get(i).disassemble());
        }
        return builder.toString();
    }

    private void saveCompiledProject(Uri uri) {
        if (busy || !compiled || projectDirectory == null) {
            return;
        }

        final File directory = projectDirectory;
        final String bytecode = bytecodeText;
        setBusy(true);
        statusView.setText(R.string.bytecode_compiler_saving);
        new Thread(() -> {
            try {
                OutputStream output = getContentResolver().openOutputStream(uri);
                if (output == null) {
                    throw new IOException("Cannot open output file");
                }
                // The saver closes the stream after it finishes the ZIP central directory.
                BytecodeProjectSaver.save(directory, bytecode, output);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    statusView.setText(R.string.bytecode_compiler_saved);
                    setBusy(false);
                });
            } catch (final Exception error) {
                showError(R.string.bytecode_compiler_save_error, error);
            }
        }).start();
    }

    private void runProject() {
        if (busy || !compiled || projectDirectory == null) {
            return;
        }

        setBusy(true);
        statusView.setText(R.string.bytecode_compiler_loading_project);
        new Thread(() -> {
            try {
                final ProjectManager manager = ProjectManager.getInstance();
                if (manager == null) {
                    throw new IllegalStateException("ProjectManager is not initialized");
                }
                manager.loadProject(projectDirectory);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    statusView.setText(R.string.bytecode_compiler_run_started);
                    setBusy(false);
                    try {
                        // The stage consumes this as a launch-scoped opt-in.  It does not change
                        // the user's persistent bytecode setting or other project launch paths.
                        StageActivity.handlePlayButton(manager, BytecodeCompilerActivity.this, true);
                    } catch (final Exception error) {
                        showError(R.string.bytecode_compiler_run_error, error);
                    }
                });
            } catch (final Exception error) {
                showError(R.string.bytecode_compiler_run_error, error);
            }
        }).start();
    }

    private void setBusy(boolean value) {
        busy = value;
        progressBar.setVisibility(value ? View.VISIBLE : View.GONE);
        updateButtons();
    }

    private void updateButtons() {
        chooseButton.setEnabled(!busy);
        compileButton.setEnabled(!busy && xml != null);
        saveButton.setEnabled(!busy && compiled && projectDirectory != null);
        runButton.setEnabled(!busy && compiled && projectDirectory != null);
    }

    private void showError(final int messageResource, final Exception error) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            String message = error.getMessage();
            if (message == null || message.trim().isEmpty()) {
                message = error.getClass().getSimpleName();
            }
            statusView.setText(getString(messageResource, message));
            setBusy(false);
        });
    }

    private void deleteQuietly(File directory) {
        try {
            BytecodeXmlProjectLoader.deleteRecursively(directory);
        } catch (IOException ignored) {
            // The original loading error is more useful to the user.
        }
    }
}
