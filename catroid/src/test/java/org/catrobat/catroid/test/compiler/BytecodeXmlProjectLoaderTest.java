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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.catrobat.catroid.utils.compiler.BytecodeXmlProjectLoader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BytecodeXmlProjectLoaderTest {
    private File temporaryDirectory;
    private File projectDirectory;

    @Before
    public void setUp() throws IOException {
        temporaryDirectory = Files.createTempDirectory("bytecode-xml-test").toFile();
        projectDirectory = new File(temporaryDirectory, "project");
    }

    @After
    public void tearDown() throws IOException {
        BytecodeXmlProjectLoader.deleteRecursively(temporaryDirectory);
    }

    @Test
    public void loadsPlainCodeXml() throws Exception {
        String xml = "<project><name>test</name></project>";
        BytecodeXmlProjectLoader.SelectedProject selected = load(xml.getBytes(StandardCharsets.UTF_8));

        assertEquals(xml, selected.getXml());
        assertEquals(BytecodeXmlProjectLoader.CODE_XML_FILE_NAME, selected.getCodeXml().getName());
        assertTrue(selected.getCodeXml().isFile());
    }

    @Test
    public void loadsZippedProject() throws Exception {
        String xml = "<project><name>zipped</name></project>";
        byte[] archive = zip(
                "code.xml", xml,
                "assets/data.txt", "payload");

        BytecodeXmlProjectLoader.SelectedProject selected = load(archive);

        assertEquals(xml, selected.getXml());
        assertTrue(new File(selected.getDirectory(), "assets/data.txt").isFile());
    }

    @Test
    public void rejectsZipEntryOutsideProject() throws Exception {
        byte[] archive = zip("../outside.txt", "bad");

        try {
            load(archive);
            fail("ZIP Slip entry was accepted");
        } catch (IOException expected) {
            assertFalse(new File(temporaryDirectory, "outside.txt").exists());
        }
    }

    private BytecodeXmlProjectLoader.SelectedProject load(byte[] bytes) throws IOException {
        return BytecodeXmlProjectLoader.load(
                new ByteArrayInputStream(bytes), projectDirectory);
    }

    private static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (int i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry(entries[i]));
                zip.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
