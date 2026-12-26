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
package org.catrobat.catroid.utils.compiler;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads a NewCatroid XML file or a zipped project into an empty cache directory. */
public final class BytecodeXmlProjectLoader {
    public static final String CODE_XML_FILE_NAME = "code.xml";
    private static final int BUFFER_SIZE = 8192;

    private BytecodeXmlProjectLoader() {
        throw new AssertionError("No instances");
    }

    /** The extracted project and the XML that should be passed to ProjectCompiler. */
    public static final class SelectedProject {
        private final File directory;
        private final File codeXml;
        private final String xml;

        private SelectedProject(File directory, File codeXml, String xml) {
            this.directory = directory;
            this.codeXml = codeXml;
            this.xml = xml;
        }

        public File getDirectory() {
            return directory;
        }

        public File getCodeXml() {
            return codeXml;
        }

        public String getXml() {
            return xml;
        }
    }

    /**
     * Loads either a ZIP project or a plain XML document. The destination must be empty.
     * The caller owns and closes {@code source}.
     */
    public static SelectedProject load(InputStream source, File directory) throws IOException {
        if (source == null) {
            throw new IOException("Cannot open selected file");
        }
        if (directory.exists()) {
            File[] children = directory.listFiles();
            if (children != null && children.length > 0) {
                throw new IOException("Project cache directory is not empty");
            }
        } else if (!directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Cannot create project cache directory");
        }

        PushbackInputStream input = new PushbackInputStream(source, 4);
        byte[] header = new byte[4];
        int headerLength = 0;
        while (headerLength < header.length) {
            int read = input.read(header, headerLength, header.length - headerLength);
            if (read < 0) {
                break;
            }
            headerLength += read;
        }
        if (headerLength > 0) {
            input.unread(header, 0, headerLength);
        }

        if (isZip(header, headerLength)) {
            unzip(input, directory);
        } else {
            copy(input, new FileOutputStream(new File(directory, CODE_XML_FILE_NAME)));
        }

        File codeXml = new File(directory, CODE_XML_FILE_NAME);
        if (!codeXml.isFile()) {
            throw new IOException("The project does not contain code.xml");
        }
        return new SelectedProject(directory, codeXml, readText(codeXml));
    }

    private static boolean isZip(byte[] header, int length) {
        if (length < 4 || header[0] != 'P' || header[1] != 'K') {
            return false;
        }
        return (header[2] == 3 && header[3] == 4)
                || (header[2] == 5 && header[3] == 6)
                || (header[2] == 7 && header[3] == 8);
    }

    private static void unzip(InputStream input, File directory) throws IOException {
        String rootPath = directory.getCanonicalPath() + File.separator;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            byte[] buffer = new byte[BUFFER_SIZE];
            while ((entry = zip.getNextEntry()) != null) {
                File output = new File(directory, entry.getName());
                if (!output.getCanonicalPath().startsWith(rootPath)) {
                    throw new IOException("Blocked ZIP entry outside project directory");
                }
                if (entry.isDirectory()) {
                    if (!output.exists() && !output.mkdirs() && !output.isDirectory()) {
                        throw new IOException("Cannot create ZIP directory");
                    }
                    continue;
                }

                File parent = output.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                    throw new IOException("Cannot create ZIP parent directory");
                }
                try (OutputStream outputStream = new FileOutputStream(output)) {
                    int read;
                    while ((read = zip.read(buffer)) >= 0) {
                        outputStream.write(buffer, 0, read);
                    }
                }
                zip.closeEntry();
            }
        }
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        try (OutputStream outputStream = output) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                outputStream.write(buffer, 0, read);
            }
        }
    }

    private static String readText(File file) throws IOException {
        try (InputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            copy(input, output);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** Deletes a file or directory tree, used only for the compiler's private cache directory. */
    public static void deleteRecursively(File file) throws IOException {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        if (!file.delete() && file.exists()) {
            throw new IOException("Cannot delete " + file.getAbsolutePath());
        }
    }
}
