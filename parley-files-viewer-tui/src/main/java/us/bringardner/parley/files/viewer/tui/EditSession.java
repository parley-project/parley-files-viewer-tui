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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.files.FileSourceCopy;
import us.bringardner.parley.files.lock.FileSourceLock;

/**
 * Lets a terminal editor ({@code $VISUAL}, {@code $EDITOR}) work on any file. A local file is
 * edited where it is. A remote one is copied to a temporary local file first; after the editor
 * exits, {@link #isChanged()} says whether it was saved, and {@link #writeBack()} copies it back.
 * {@link #isRemoteChanged()} warns when someone else changed the remote file meanwhile.
 */
public final class EditSession implements AutoCloseable {

	/** the biggest remote file that is copied here to edit, unless -Dparley.files.viewer.edit.maxBytes says otherwise */
	public static final long DEFAULT_MAX_BYTES = 64L*1024*1024;

	/** The remote file is not as it was when the session started, so it was not replaced. */
	public static class RemoteChangedException extends IOException {
		private static final long serialVersionUID = 1L;
		public RemoteChangedException(String message) {
			super(message);
		}
	}

	/** Another process holds a lock on the remote file, so it was not replaced. */
	public static class LockedException extends IOException {
		private static final long serialVersionUID = 1L;
		public LockedException(String message) {
			super(message);
		}
	}

	public static long maxBytes() {
		return Long.getLong("parley.files.viewer.edit.maxBytes", DEFAULT_MAX_BYTES);
	}

	private final FileSource file;
	private final File localFile;
	private final File tempDir;
	/** null when the file didn't exist when the session started: the editor creates it when it saves */
	private final byte[] startHash;
	private final boolean existedAtStart;
	private final long remoteModified;
	private final long remoteLength;
	private boolean kept;

	private EditSession(FileSource file, File localFile, File tempDir) throws IOException {
		this.file = file;
		this.localFile = localFile;
		this.tempDir = tempDir;
		this.startHash = localFile.exists() ? hash(localFile) : null;
		this.existedAtStart = file.exists();
		// the content's own time and length, so a symbolic link is judged by what it leads to
		this.remoteModified = tempDir == null || !existedAtStart ? 0 : file.contentLastModified();
		this.remoteLength = tempDir == null || !existedAtStart ? 0 : file.contentLength();
	}

	/** Start editing file: stages it locally if it isn't local already. */
	public static EditSession open(FileSource file) throws IOException {
		if( file.isDirectory()) {
			throw new IOException(file.getAbsolutePath()+" is a directory");
		}
		if( FileOps.isLocal(file)) {
			return new EditSession(file, FileOps.toLocalFile(file), null);
		}
		if( file.exists() ) {
			long max = maxBytes();
			long size = file.contentLength();
			if( size > max ) {
				throw new IOException("too large to edit here ("+size+" bytes; the limit is "+max
						+", set parley.files.viewer.edit.maxBytes to change it)");
			}
		}
		File dir = Files.createTempDirectory("parley-edit").toFile();
		File local = new File(dir, file.getName());
		try {
			if( file.exists()) {
				FileSourceCopy.copy(file, FileOps.fromLocalFile(local));
			}
			// (a file that doesn't exist is not made here: the editor makes it when it saves, so
			// saving an empty file is a change too)
			return new EditSession(file, local, dir);
		} catch (IOException | RuntimeException e) {
			local.delete();
			dir.delete();
			throw e;
		}
	}

	public FileSource getFile() {
		return file;
	}

	/** The file the editor should open. */
	public File getLocalFile() {
		return localFile;
	}

	/** True when the file was copied here from another file system. */
	public boolean isRemote() {
		return tempDir != null;
	}

	/**
	 * True if the local copy's content is different from when the session started. For a file
	 * that didn't exist, true once the editor has saved it, even if it saved nothing in it.
	 */
	public boolean isChanged() throws IOException {
		if( !localFile.exists()) {
			return false;
		}
		return startHash == null || !Arrays.equals(startHash, hash(localFile));
	}

	/**
	 * True if the remote file was changed by someone else since it was copied here: a different
	 * content time or length (of what a link leads to), or it was removed or, if it didn't exist,
	 * made.
	 */
	public boolean isRemoteChanged() throws IOException {
		if( !isRemote()) {
			return false;
		}
		if( file.exists() != existedAtStart) {
			return true;
		}
		return existedAtStart && (file.contentLastModified() != remoteModified || file.contentLength() != remoteLength);
	}

	/** Copy the edited file back over the remote one, unless it changed there meanwhile. Nothing to do for a local file. */
	public void writeBack() throws IOException {
		writeBack(false);
	}

	/**
	 * Copy the edited file back over the remote one. Nothing to do for a local file. The remote
	 * file is locked while it is written and checked again under the lock. Where its file system
	 * replaces a file in one step the copy goes to a hidden file beside it that is then renamed
	 * over it, so a failure never leaves a half-written file; otherwise it is written in place.
	 * @param force replace it even though it has changed since the session started
	 * @throws RemoteChangedException if it changed and force is false
	 * @throws LockedException if another process holds a lock on it
	 */
	public void writeBack(boolean force) throws IOException {
		if( !isRemote() ) {
			return;
		}
		FileSourceLock lock = null;
		if( file.exists() ) {
			try {
				lock = file.tryLock(false);
			} catch( java.nio.channels.OverlappingFileLockException e ) {
				throw new LockedException(file.getName()+" is locked by another process");
			}
			if( lock == null ) {
				throw new LockedException(file.getName()+" is locked by another process");
			}
		}
		try {
			if( !force && isRemoteChanged() ) {
				throw new RemoteChangedException(file.getName()+" was changed on the server while you edited it");
			}
			write();
		} finally {
			if( lock != null ) {
				try {
					lock.release();
				} catch( IOException e ) {
					// it is saved: a lock that can't be released is not a reason to say it wasn't
				}
			}
		}
	}

	private void write() throws IOException {
		FileSource from = FileOps.fromLocalFile(localFile);
		FileSource parent = file.getParentFile();
		if( existedAtStart && file.exists() && parent != null && file.getCapabilities().atomicReplace() ) {
			FileSource temp = parent.getChild("."+file.getName()+".edit-"+Long.toHexString(System.nanoTime()));
			boolean done = false;
			try {
				FileSourceCopy.copy(from, temp);
				copyAccess(file, temp);
				done = temp.renameTo(file, true);
				if( !done ) {
					throw new IOException("could not replace "+file.getName());
				}
			} finally {
				if( !done ) {
					temp.delete();
				}
			}
			return;
		}
		FileSourceCopy.copy(from, file);
	}

	/** the new file gets the old one's permissions, as far as the file system can say and set them */
	private static void copyAccess(FileSource from, FileSource to) {
		try {
			to.setOwnerReadable(from.canOwnerRead());
			to.setOwnerWritable(from.canOwnerWrite());
			to.setOwnerExecutable(from.canOwnerExecute());
			to.setGroupReadable(from.canGroupRead());
			to.setGroupWritable(from.canGroupWrite());
			to.setGroupExecutable(from.canGroupExecute());
			to.setOtherReadable(from.canOtherRead());
			to.setOtherWritable(from.canOtherWrite());
			to.setOtherExecutable(from.canOtherExecute());
		} catch( IOException | RuntimeException e ) {
			// a file system with no permissions to copy
		}
	}

	/**
	 * Keep the edited copy: close() leaves it where it is. For when it could not be saved (the
	 * editor failed, the copy back failed, or the person chose not to replace a file that changed
	 * on the server), so what was typed is not lost.
	 * @return the file that holds it (the local file itself if nothing was staged)
	 */
	public File keepCopy() {
		kept = true;
		return localFile;
	}

	/** Remove the temporary copy, if there is one and it wasn't kept ({@link #keepCopy()}). */
	@Override
	public void close() {
		if( tempDir != null && !kept ) {
			File[] kids = tempDir.listFiles();
			if( kids != null ) {
				for(File kid : kids) {
					kid.delete();
				}
			}
			tempDir.delete();
		}
	}

	/** The command that edits a file: $VISUAL, else $EDITOR, else vi (notepad on Windows). */
	public static List<String> editorCommand(File file) {
		String editor = System.getenv("VISUAL");
		if( editor == null || editor.trim().isEmpty()) {
			editor = System.getenv("EDITOR");
		}
		if( editor == null || editor.trim().isEmpty()) {
			editor = isWindows() ? "notepad" : "vi";
		}
		List<String> ret = new ArrayList<>(Arrays.asList(editor.trim().split("\\s+")));
		ret.add(file.getAbsolutePath());
		return ret;
	}

	/** The command that opens a shell: $SHELL, else /bin/sh (cmd.exe on Windows). */
	public static List<String> shellCommand() {
		if( isWindows()) {
			String comspec = System.getenv("COMSPEC");
			return Arrays.asList(comspec == null ? "cmd.exe" : comspec);
		}
		String shell = System.getenv("SHELL");
		return Arrays.asList(shell == null || shell.isEmpty() ? "/bin/sh" : shell);
	}

	static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}

	private static byte[] hash(File file) throws IOException {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			try (InputStream in = Files.newInputStream(file.toPath())) {
				byte[] buf = new byte[64*1024];
				int n;
				while( (n = in.read(buf)) > 0 ) {
					md.update(buf, 0, n);
				}
			}
			return md.digest();
		} catch (NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
	}
}
