package us.bringardner.parley.files.viewer.tui.termui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.files.viewer.tui.FileOps;

/** The list of files the connection form offers for a local-file setting (an SSH key, a keytab), through the file source. */
class ConnectFormFilesTest {

	@TempDir
	Path tmp;

	private FileSource dir() throws Exception {
		return FileOps.local(tmp.toString());
	}

	@Test
	void theChoicesAreTheVisibleFilesByNameAndNotFoldersOrHiddenOnes() throws Exception {
		Files.writeString(tmp.resolve("b.pem"), "x");
		Files.writeString(tmp.resolve("A.key"), "x");
		Files.writeString(tmp.resolve(".hidden"), "x");
		Files.createDirectory(tmp.resolve("sub"));
		assertEquals(List.of(FileOps.abbreviateHome(tmp.resolve("A.key").toString()),
				FileOps.abbreviateHome(tmp.resolve("b.pem").toString())), ConnectForm.fileChoices(dir()));
	}

	@Test
	void atMostAHundredAreOffered() throws Exception {
		for(int i = 0; i < 120; i++) {
			Files.writeString(tmp.resolve(String.format("f%03d", i)), "x");
		}
		assertEquals(100, ConnectForm.fileChoices(dir()).size());
	}

	@Test
	void noFolderHasNoChoices() throws Exception {
		assertTrue(ConnectForm.fileChoices(null).isEmpty());
	}

	@Test
	void whatWasTypedIsTheStartWhenItIsThere() throws Exception {
		Path file = Files.writeString(tmp.resolve("id_key"), "x");
		assertEquals(file.toString(), ConnectForm.startFor(file.toString()).getAbsolutePath());
	}

	@Test
	void aNameNotThereStartsInItsFolderWhenThatIsThere() throws Exception {
		assertEquals(tmp.toString(), ConnectForm.startFor(tmp.resolve("none").toString()).getAbsolutePath());
	}

	@Test
	void nothingTypedStartsInAFolder() throws Exception {
		assertTrue(ConnectForm.startFor("").isDirectory());
		assertTrue(ConnectForm.startFor(null).isDirectory());
	}
}
