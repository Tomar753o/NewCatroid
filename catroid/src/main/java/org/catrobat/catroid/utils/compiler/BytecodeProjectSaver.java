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

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Writes an importable Catroid project archive with a bytecode listing and project resources. */
public final class BytecodeProjectSaver {
    public static final String BYTECODE_FILE_NAME = "bytecode.txt";
    private static final int BUFFER_SIZE = 8192;

    private BytecodeProjectSaver() {
        throw new AssertionError("No instances");
    }

    /**
     * Saves {@code bytecode} as {@value #BYTECODE_FILE_NAME} and recursively adds the complete
     * Catroid project. The root code.xml is included so Catroid can import the archive. A stale
     * root bytecode.txt is replaced by the current compilation result. The output stream is closed
     * by this method.
     */
    public static void save(File projectDirectory, String bytecode, OutputStream output)
            throws IOException {
        if (projectDirectory == null || !projectDirectory.isDirectory()) {
            throw new IOException("Project directory does not exist");
        }
        if (bytecode == null) {
            throw new IOException("Bytecode is not available");
        }
        if (output == null) {
            throw new IOException("Cannot open output file");
        }

        File root = projectDirectory.getCanonicalFile();
        File codeXml = new File(root, BytecodeXmlProjectLoader.CODE_XML_FILE_NAME);
        if (!codeXml.isFile()) {
            throw new IOException("Project does not contain root code.xml");
        }
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            writeTextEntry(zip, BYTECODE_FILE_NAME, bytecode);
            addChildren(zip, root, root);
        }
    }

    private static void addChildren(ZipOutputStream zip, File root, File directory) throws IOException {
        File[] children = directory.listFiles();
        if (children == null) {
            throw new IOException("Cannot read project directory " + directory.getAbsolutePath());
        }
        Arrays.sort(children, (first, second) -> first.getName().compareTo(second.getName()));

        for (File child : children) {
            if (Files.isSymbolicLink(child.toPath())) {
                throw new IOException("Symbolic links are not supported in project resources");
            }

            String relativePath = relativePath(root, child);
            // Keep the root code.xml: it is required by Catroid's project importer.
            if (BYTECODE_FILE_NAME.equals(relativePath)) {
                continue;
            }

            if (child.isDirectory()) {
                zip.putNextEntry(new ZipEntry(relativePath + "/"));
                zip.closeEntry();
                addChildren(zip, root, child);
            } else if (child.isFile()) {
                zip.putNextEntry(new ZipEntry(relativePath));
                try (InputStream input = new FileInputStream(child)) {
                    copy(input, zip);
                }
                zip.closeEntry();
            }
        }
    }

    private static String relativePath(File root, File file) throws IOException {
        String rootPath = root.getCanonicalPath() + File.separator;
        String filePath = file.getCanonicalPath();
        if (!filePath.startsWith(rootPath)) {
            throw new IOException("Blocked project resource outside project directory");
        }
        return filePath.substring(rootPath.length()).replace(File.separatorChar, '/');
    }

    private static void writeTextEntry(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        int read;
        while ((read = input.read(buffer)) >= 0) {
            output.write(buffer, 0, read);
        }
    }
}
