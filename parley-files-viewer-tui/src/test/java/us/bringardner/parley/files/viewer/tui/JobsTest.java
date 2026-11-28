/**
 * <PRE>
 *
 * Copyright Tony Bringardner 2026 <A href="http://bringardner.com/tony">Tony Bringardner</A>
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *       <A href="http://www.apache.org/licenses/LICENSE-2.0">http://www.apache.org/licenses/LICENSE-2.0</A>
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 *  </PRE>
 *
 *	@author Tony Bringardner
 */
package us.bringardner.parley.files.viewer.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.files.lock.FileSourceLock;
import us.bringardner.parley.files.memory.MemoryFileSourceFactory;

/** The screen-free parts: copy, move, search, delete, edit staging and preview. */
public class JobsTest {

	@TempDir
	Path tmp;

	private FileSource local(String rel) throws IOException {
		return FileOps.fromLocalFile(tmp.resolve(rel).toFile());
	}

	private static void write(FileSource f, String text) throws IOException {
		try (OutputStream out = f.getOutputStream()) {
			out.write(text.getBytes(StandardCharsets.UTF_8));
		}
	}

	private static String read(FileSource f) throws IOException {
		try (InputStream in = f.getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/** src/a.txt, src/sub/b.txt, src/sub/c.java */
	private FileSource tree() throws IOException {
		FileSource src = local("src");
		assertTrue(src.getChild("sub").mkdirs());
		write(src.getChild("a.txt"), "hello world\n");
		write(src.getChild("sub").getChild("b.txt"), "nothing here\n");
		write(src.getChild("sub").getChild("c.java"), "class C { // hello\n}\n");
		return src;
	}

	@Test
	public void copiesDirectoryTree() throws IOException {
		FileSource src = tree();
		FileSource dest = local("dest");
		assertTrue(dest.mkdirs());
		CopyJob job = new CopyJob(Collections.singletonList(src), dest, false, null);
		job.run();
		assertEquals(3, job.getResult().getFiles());
		assertTrue(job.getResult().getErrors().isEmpty(), job.getResult().getErrors().toString());
		assertEquals("hello world\n", read(dest.getChild("src").getChild("a.txt")));
		assertEquals("class C { // hello\n}\n", read(dest.getChild("src").getChild("sub").getChild("c.java")));
		assertTrue(src.exists());
	}

	@Test
	public void movesWithinOneFileSystem() throws IOException {
		FileSource src = tree();
		FileSource dest = local("dest");
		assertTrue(dest.mkdirs());
		CopyJob job = new CopyJob(Collections.singletonList(src), dest, true, null);
		job.run();
		assertTrue(job.getResult().getErrors().isEmpty(), job.getResult().getErrors().toString());
		assertFalse(src.exists());
		assertEquals("nothing here\n", read(dest.getChild("src").getChild("sub").getChild("b.txt")));
	}

	@Test
	public void copiesAndMovesAcrossFileSystems() throws IOException {
		MemoryFileSourceFactory memory = new MemoryFileSourceFactory();
		memory.connect();
		FileSource mdir = memory.createFileSource("/work");
		assertTrue(mdir.mkdirs());

		FileSource src = tree();
		CopyJob copy = new CopyJob(Collections.singletonList(src), mdir, false, null);
		copy.run();
		assertEquals(3, copy.getResult().getFiles());
		assertEquals("hello world\n", read(mdir.getChild("src").getChild("a.txt")));

		// and back again, as a move: the memory copy goes away
		FileSource back = local("back");
		assertTrue(back.mkdirs());
		CopyJob move = new CopyJob(Collections.singletonList(mdir.getChild("src")), back, true, null);
		move.run();
		assertTrue(move.getResult().getErrors().isEmpty(), move.getResult().getErrors().toString());
		assertFalse(mdir.getChild("src").exists());
		assertEquals("class C { // hello\n}\n", read(back.getChild("src").getChild("sub").getChild("c.java")));
	}

	@Test
	public void conflictsAskAndSkipAll() throws IOException {
		FileSource src = tree();
		FileSource dest = local("dest");
		assertTrue(dest.mkdirs());
		new CopyJob(Collections.singletonList(src), dest, false, null).run();
		write(src.getChild("a.txt"), "changed\n");

		List<String> asked = new ArrayList<>();
		CopyJob again = new CopyJob(Collections.singletonList(src), dest, false, new CopyJob.Listener() {
			@Override
			public CopyJob.Conflict conflict(FileSource from, FileSource existing) {
				asked.add(existing.getName());
				return CopyJob.Conflict.SKIP_ALL;
			}
		});
		again.run();
		assertEquals(1, asked.size());   // asked once, then "all" stands
		assertEquals(3, again.getResult().getSkipped());
		assertEquals("hello world\n", read(dest.getChild("src").getChild("a.txt")));

		CopyJob over = new CopyJob(Collections.singletonList(src.getChild("a.txt")), dest.getChild("src"), false,
				new CopyJob.Listener() {
					@Override
					public CopyJob.Conflict conflict(FileSource from, FileSource existing) {
						return CopyJob.Conflict.OVERWRITE;
					}
				});
		over.run();
		assertEquals("changed\n", read(dest.getChild("src").getChild("a.txt")));
	}

	/** Only the files a test expects: no hidden copies left behind. */
	private static List<String> names(FileSource dir) throws IOException {
		List<String> ret = new ArrayList<>();
		for(FileSource f : dir.listFiles()) {
			ret.add(f.getName());
		}
		Collections.sort(ret);
		return ret;
	}

	private CopyJob overwrite(FileSource from, FileSource destDir, java.util.function.Consumer<CopyJob> onFile) {
		CopyJob[] job = new CopyJob[1];
		job[0] = new CopyJob(Collections.singletonList(from), destDir, false, new CopyJob.Listener() {
			@Override
			public CopyJob.Conflict conflict(FileSource f, FileSource existing) {
				return CopyJob.Conflict.OVERWRITE;
			}

			@Override
			public void file(FileSource f, FileSource to) {
				onFile.accept(job[0]);
			}
		});
		return job[0];
	}

	@Test
	public void overwriteLeavesNoTemporaryFile() throws IOException {
		FileSource src = local("src");
		FileSource dest = local("dest");
		assertTrue(src.mkdirs());
		assertTrue(dest.mkdirs());
		write(src.getChild("a.txt"), "new\n");
		write(dest.getChild("a.txt"), "old\n");
		CopyJob job = overwrite(src.getChild("a.txt"), dest, j->{});
		job.run();
		assertTrue(job.getResult().getErrors().isEmpty(), job.getResult().getErrors().toString());
		assertEquals("new\n", read(dest.getChild("a.txt")));
		assertEquals(Arrays.asList("a.txt"), names(dest));
	}

	@Test
	public void canceledOverwriteKeepsTheOldFile() throws IOException {
		FileSource src = local("src");
		FileSource dest = local("dest");
		assertTrue(src.mkdirs());
		assertTrue(dest.mkdirs());
		write(src.getChild("a.txt"), "new\n");
		write(dest.getChild("a.txt"), "old\n");
		CopyJob job = overwrite(src.getChild("a.txt"), dest, CopyJob::cancel);
		job.run();
		assertEquals("old\n", read(dest.getChild("a.txt")));
		assertEquals(Arrays.asList("a.txt"), names(dest));
	}

	@Test
	public void failedOverwriteKeepsTheOldFile() throws IOException {
		FileSource src = local("src");
		FileSource dest = local("dest");
		assertTrue(src.mkdirs());
		assertTrue(dest.mkdirs());
		FileSource from = src.getChild("a.txt");
		write(from, "new\n");
		write(dest.getChild("a.txt"), "old\n");
		// the source can't be read when its turn comes
		CopyJob job = overwrite(from, dest, j->{
			try {
				assertTrue(from.delete());
			} catch (IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		});
		job.run();
		assertFalse(job.getResult().getErrors().isEmpty());
		assertEquals("old\n", read(dest.getChild("a.txt")));
		assertEquals(Arrays.asList("a.txt"), names(dest));
	}

	@Test
	public void refusesCopyIntoItselfOrSameDirectory() throws IOException {
		FileSource src = tree();
		CopyJob into = new CopyJob(Collections.singletonList(src), src.getChild("sub"), false, null);
		into.run();
		assertEquals(1, into.getResult().getErrors().size());

		CopyJob same = new CopyJob(Collections.singletonList(src.getChild("a.txt")), src, false, null);
		same.run();
		assertEquals(1, same.getResult().getErrors().size());
	}

	@Test
	public void searchesByNameAndText() throws IOException {
		FileSource src = tree();
		List<String> byName = new ArrayList<>();
		new SearchJob(src, "*.java", null, true, false, (f, line)->byName.add(f.getName())).run();
		assertEquals(Arrays.asList("c.java"), byName);

		List<String> byText = new ArrayList<>();
		new SearchJob(src, "*", "HELLO", true, false, (f, line)->byText.add(f.getName())).run();
		Collections.sort(byText);
		assertEquals(Arrays.asList("a.txt", "c.java"), byText);

		List<String> caseSensitive = new ArrayList<>();
		new SearchJob(src, null, "HELLO", false, false, (f, line)->caseSensitive.add(f.getName())).run();
		assertTrue(caseSensitive.isEmpty());
	}

	@Test
	public void globs() {
		assertTrue(SearchJob.globToPattern("*.java", false).matcher("A.java").matches());
		assertFalse(SearchJob.globToPattern("*.java", false).matcher("A.javax").matches());
		assertTrue(SearchJob.globToPattern("?.[ch]", false).matcher("x.h").matches());
		assertTrue(SearchJob.globToPattern("a+b(1).txt", false).matcher("a+b(1).txt").matches());
		assertTrue(SearchJob.globToPattern("README*", true).matcher("readme.md").matches());
	}

	@Test
	public void deletesRecursively() throws IOException {
		FileSource src = tree();
		assertEquals(5, FileOps.deleteRecursive(src, null));
		assertFalse(src.exists());
	}

	@Test
	public void editStagesRemoteFilesAndWritesBack() throws IOException {
		MemoryFileSourceFactory memory = new MemoryFileSourceFactory();
		memory.connect();
		FileSource remote = memory.createFileSource("/notes.txt");
		write(remote, "one\n");

		try (EditSession session = EditSession.open(remote)) {
			assertTrue(session.isRemote());
			File local = session.getLocalFile();
			assertEquals("notes.txt", local.getName());
			assertFalse(session.isChanged());
			Files.write(local.toPath(), "one\ntwo\n".getBytes(StandardCharsets.UTF_8));
			assertTrue(session.isChanged());
			assertFalse(session.isRemoteChanged());
			session.writeBack();
		}
		assertEquals("one\ntwo\n", read(remote));
	}

	private static MemoryFileSourceFactory memory() throws IOException {
		MemoryFileSourceFactory ret = new MemoryFileSourceFactory();
		ret.connect();
		return ret;
	}

	private static void deleteQuietly(File dir) {
		File[] kids = dir.listFiles();
		if( kids != null ) {
			for(File kid : kids) {
				kid.delete();
			}
		}
		dir.delete();
	}

	@Test
	public void editRemovesItsCopyUnlessKept() throws IOException {
		FileSource remote = memory().createFileSource("/c.txt");
		write(remote, "one\n");
		File dir;
		try (EditSession session = EditSession.open(remote)) {
			dir = session.getLocalFile().getParentFile();
			assertTrue(dir.exists());
		}
		assertFalse(dir.exists());
	}

	@Test
	public void editKeepsTheCopyWhenAsked() throws IOException {
		FileSource remote = memory().createFileSource("/k.txt");
		write(remote, "one\n");
		File local;
		try (EditSession session = EditSession.open(remote)) {
			local = session.getLocalFile();
			Files.write(local.toPath(), "typed by the person\n".getBytes(StandardCharsets.UTF_8));
			assertEquals(local, session.keepCopy());
		}
		try {
			assertTrue(local.exists());
			assertEquals("typed by the person\n", new String(Files.readAllBytes(local.toPath()), StandardCharsets.UTF_8));
			assertEquals("one\n", read(remote));
		} finally {
			deleteQuietly(local.getParentFile());
		}
	}

	@Test
	public void editMakesAFileThatDidNotExistWhenTheEditorSavesIt() throws IOException {
		FileSource remote = memory().createFileSource("/new.txt");
		assertFalse(remote.exists());
		try (EditSession session = EditSession.open(remote)) {
			assertTrue(session.isRemote());
			// the editor hasn't saved: nothing to copy back
			assertFalse(session.isChanged());
			assertFalse(session.isRemoteChanged());
			// it saves an empty file: that is a change too
			assertTrue(session.getLocalFile().createNewFile());
			assertTrue(session.isChanged());
			session.writeBack();
		}
		assertTrue(remote.exists());
		assertEquals("", read(remote));
	}

	@Test
	public void editOfALocalFileThatDoesNotExistIsOpened() throws IOException {
		FileSource f = local("fresh.txt");
		try (EditSession session = EditSession.open(f)) {
			assertFalse(session.isRemote());
			assertFalse(session.isChanged());
			Files.write(session.getLocalFile().toPath(), "x".getBytes(StandardCharsets.UTF_8));
			assertTrue(session.isChanged());
		}
		assertEquals("x", read(f));
	}

	@Test
	public void editNoticesTheRemoteFileChangingOrGoingAway() throws IOException {
		MemoryFileSourceFactory memory = memory();
		FileSource changed = memory.createFileSource("/a.txt");
		write(changed, "one\n");
		try (EditSession session = EditSession.open(changed)) {
			assertFalse(session.isRemoteChanged());
			write(changed, "one\ntwo, from someone else\n");
			assertTrue(session.isRemoteChanged());
		}
		FileSource gone = memory.createFileSource("/b.txt");
		write(gone, "one\n");
		try (EditSession session = EditSession.open(gone)) {
			assertTrue(gone.delete());
			assertTrue(session.isRemoteChanged());
		}
		FileSource appeared = memory.createFileSource("/c2.txt");
		try (EditSession session = EditSession.open(appeared)) {
			write(appeared, "made meanwhile\n");
			assertTrue(session.isRemoteChanged());
		}
	}

	@Test
	public void editWriteBackRefusesAChangedFileUnlessForced() throws IOException {
		FileSource remote = memory().createFileSource("/r.txt");
		write(remote, "one\n");
		try (EditSession session = EditSession.open(remote)) {
			Files.write(session.getLocalFile().toPath(), "mine\n".getBytes(StandardCharsets.UTF_8));
			write(remote, "someone else's, longer\n");
			assertThrows(EditSession.RemoteChangedException.class, ()->session.writeBack());
			assertEquals("someone else's, longer\n", read(remote));
			session.writeBack(true);
		}
		assertEquals("mine\n", read(remote));
	}

	@Test
	public void editWriteBackLeavesNoTemporaryFileBeside() throws IOException {
		FileSource dir = memory().createFileSource("/d");
		assertTrue(dir.mkdirs());
		FileSource remote = dir.getChild("s.txt");
		write(remote, "one\n");
		try (EditSession session = EditSession.open(remote)) {
			Files.write(session.getLocalFile().toPath(), "two\n".getBytes(StandardCharsets.UTF_8));
			session.writeBack();
		}
		assertEquals("two\n", read(remote));
		assertEquals(1, dir.listFiles().length);
	}

	@Test
	public void editWriteBackIsRefusedWhileAnotherProcessHoldsTheLock() throws IOException {
		FileSource remote = memory().createFileSource("/l.txt");
		write(remote, "one\n");
		try (EditSession session = EditSession.open(remote)) {
			Files.write(session.getLocalFile().toPath(), "two\n".getBytes(StandardCharsets.UTF_8));
			FileSourceLock held = remote.tryLock(false);
			assertNotNull(held);
			try {
				assertThrows(EditSession.LockedException.class, ()->session.writeBack());
			} finally {
				held.release();
			}
			assertEquals("one\n", read(remote));
			session.writeBack();
		}
		assertEquals("two\n", read(remote));
	}

	@Test
	public void editRefusesARemoteFileOverTheSizeLimit() throws IOException {
		FileSource remote = memory().createFileSource("/big.txt");
		write(remote, "0123456789");
		String key = "parley.files.viewer.edit.maxBytes";
		String old = System.getProperty(key);
		System.setProperty(key, "5");
		try {
			IOException e = assertThrows(IOException.class, ()->EditSession.open(remote));
			assertTrue(e.getMessage().contains("too large"));
			System.setProperty(key, "10");
			try (EditSession session = EditSession.open(remote)) {
				assertTrue(session.isRemote());
			}
		} finally {
			if( old == null ) {
				System.clearProperty(key);
			} else {
				System.setProperty(key, old);
			}
		}
	}

	@Test
	public void editsLocalFilesInPlace() throws IOException {
		FileSource f = local("x.txt");
		write(f, "x");
		try (EditSession session = EditSession.open(f)) {
			assertFalse(session.isRemote());
			assertEquals(tmp.resolve("x.txt").toFile().getCanonicalFile(), session.getLocalFile().getCanonicalFile());
		}
		assertTrue(f.exists());
	}

	@Test
	public void previewsTextAndBinary() throws IOException {
		FileSource text = local("t.txt");
		write(text, "line\tone\n");
		Preview p = Preview.of(text);
		assertFalse(p.isBinary());
		assertEquals("line    one\n", p.getText());

		FileSource bin = local("b.bin");
		try (OutputStream out = bin.getOutputStream()) {
			out.write(new byte[] {0, 1, 2, 'A'});
		}
		Preview b = Preview.of(bin);
		assertTrue(b.isBinary());
		assertTrue(b.getText().startsWith("00000000  00 01 02 41"), b.getText());

		Preview cut = Preview.of(text, 4);
		assertTrue(cut.isTruncated());
	}

	@Test
	public void formats() {
		assertEquals("512 B", FileOps.formatSize(512));
		assertEquals("1.5 K", FileOps.formatSize(1536));
		assertEquals("20 M", FileOps.formatSize(20L*1024*1024));
		assertEquals("", FileOps.formatDate(0));
	}

	@Test
	public void pathsRelativeToTheSearchRoot() throws IOException {
		FileSource root = FileOps.fromLocalFile(tmp.toFile());
		FileSource deep = FileOps.fromLocalFile(tmp.resolve("sub/deep.txt").toFile());
		assertEquals("sub/deep.txt".replace('/', java.io.File.separatorChar), FileOps.relativePath(root, deep));
		// not under it: the absolute path
		FileSource other = FileOps.fromLocalFile(tmp.getParent().toFile());
		assertEquals(other.getAbsolutePath(), FileOps.relativePath(root, other));
	}

	@Test
	public void listsInstalledFileSystems() throws IOException {
		List<String> types = Connections.types();
		assertEquals("fileproxy", types.get(0));
		assertTrue(types.contains("memory"), types.toString());
		assertTrue(types.contains("sftp"), types.toString());
		assertNotNull(Connections.create("memory"));
		assertNull(us.bringardner.parley.files.FileSourceFactory.getFileSourceFactory("nope"));
	}
}
