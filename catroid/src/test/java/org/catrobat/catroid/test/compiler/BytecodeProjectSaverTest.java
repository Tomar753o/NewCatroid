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
package org.catrobat.catroid.test.compiler;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.catrobat.catroid.utils.compiler.BytecodeProjectSaver;
import org.catrobat.catroid.utils.compiler.BytecodeXmlProjectLoader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BytecodeProjectSaverTest {
    private File temporaryDirectory;

    @Before
    public void setUp() throws IOException {
        temporaryDirectory = Files.createTempDirectory("bytecode-saver-test").toFile();
    }

    @After
    public void tearDown() throws IOException {
        BytecodeXmlProjectLoader.deleteRecursively(temporaryDirectory);
    }

    @Test
    public void savesImportableProjectWithBytecodeAndResources() throws Exception {
        File project = new File(temporaryDirectory, "project");
        assertTrue(project.mkdirs());
        String projectXml = "<program><header><programName>test</programName></header></program>";
        write(new File(project, "code.xml"), projectXml);
        write(new File(project, "bytecode.txt"), "stale bytecode");

        File images = new File(project, "images");
        assertTrue(images.mkdirs());
        write(new File(images, "look.txt"), "look resource");
        File sounds = new File(project, "sounds");
        assertTrue(sounds.mkdirs());
        write(new File(sounds, "sound.txt"), "sound resource");
        assertTrue(new File(project, "empty").mkdir());

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        BytecodeProjectSaver.save(project, "0: HALT\n", output);
        byte[] archive = output.toByteArray();
        Map<String, byte[]> entries = readZip(archive);

        assertEquals(projectXml, text(entries.get("code.xml")));
        assertEquals("0: HALT\n", text(entries.get(BytecodeProjectSaver.BYTECODE_FILE_NAME)));
        assertEquals("look resource", text(entries.get("images/look.txt")));
        assertEquals("sound resource", text(entries.get("sounds/sound.txt")));
        assertTrue(entries.containsKey("empty/"));

        // The same archive must be accepted by the existing project loader.
        File importedDirectory = new File(temporaryDirectory, "imported");
        BytecodeXmlProjectLoader.SelectedProject imported = BytecodeXmlProjectLoader.load(
                new ByteArrayInputStream(archive), importedDirectory);
        assertEquals(projectXml, imported.getXml());
        assertTrue(new File(importedDirectory, "images/look.txt").isFile());
        assertTrue(new File(importedDirectory, "sounds/sound.txt").isFile());
    }

    @Test
    public void keepsRootAndNestedCodeXml() throws Exception {
        File project = new File(temporaryDirectory, "project");
        File scene = new File(project, "scene");
        assertTrue(scene.mkdirs());
        write(new File(project, "code.xml"), "root project");
        write(new File(scene, "code.xml"), "nested resource");

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        BytecodeProjectSaver.save(project, "bytecode", output);
        Map<String, byte[]> entries = readZip(output.toByteArray());

        assertEquals("root project", text(entries.get("code.xml")));
        assertEquals("nested resource", text(entries.get("scene/code.xml")));
    }

    @Test
    public void rejectsProjectWithoutRootCodeXml() throws Exception {
        File project = new File(temporaryDirectory, "project");
        File images = new File(project, "images");
        assertTrue(images.mkdirs());
        write(new File(images, "look.txt"), "resource");

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            BytecodeProjectSaver.save(project, "", output);
            fail("A project without root code.xml must not be exported as an importable project");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("code.xml"));
        }
    }

    private static void write(File file, String value) throws IOException {
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String text(byte[] value) {
        if (value == null) {
            return null;
        }
        return new String(value, StandardCharsets.UTF_8);
    }

    private static Map<String, byte[]> readZip(byte[] bytes) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                ByteArrayOutputStream content = new ByteArrayOutputStream();
                byte[] buffer = new byte[1024];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    content.write(buffer, 0, read);
                }
                entries.put(entry.getName(), content.toByteArray());
                input.closeEntry();
            }
        }
        return entries;
    }
}
