use std::collections::HashSet;
use std::ffi::OsStr;
#[cfg(not(unix))]
use std::fs;
use std::fs::File;
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

#[cfg(not(unix))]
use portable as platform;
#[cfg(unix)]
use unix as platform;

pub(crate) use platform::open_source;

pub(crate) fn open_file_path(file: &File, fallback: &Path) -> PathBuf {
    #[cfg(any(target_os = "linux", target_os = "android"))]
    {
        use std::os::fd::AsRawFd;
        let _ = fallback;
        return PathBuf::from(format!("/proc/self/fd/{}", file.as_raw_fd()));
    }
    #[cfg(not(any(target_os = "linux", target_os = "android")))]
    {
        let _ = file;
        fallback.to_owned()
    }
}

pub(crate) struct Directory {
    path: PathBuf,
    inner: platform::Directory,
}

impl Directory {
    pub(crate) fn open(path: &Path) -> io::Result<Self> {
        Ok(Self {
            inner: platform::Directory::open(path)?,
            path: path.to_owned(),
        })
    }

    pub(crate) fn path(&self) -> &Path {
        &self.path
    }

    pub(crate) fn child(&self, name: &OsStr, exclusive: bool) -> io::Result<Self> {
        Ok(Self {
            inner: self.inner.child(name, exclusive)?,
            path: self.path.join(name),
        })
    }

    pub(crate) fn reserve(&self, name: &str, overwrite: bool) -> io::Result<Self> {
        for suffix in 0.. {
            let candidate = if suffix == 0 {
                name.to_owned()
            } else {
                format!("{name}_{suffix}")
            };
            match self.child(OsStr::new(&candidate), !overwrite) {
                Err(error) if !overwrite && error.kind() == io::ErrorKind::AlreadyExists => {
                    continue
                }
                result => return result,
            }
        }
        unreachable!()
    }

    pub(crate) fn publish(
        &self,
        source: &Path,
        name: &OsStr,
        overwrite: bool,
        cancel: Option<&AtomicBool>,
    ) -> io::Result<bool> {
        let mut source = File::open(source)?;
        self.inner.publish(name, overwrite, |output| {
            let mut buffer = [0; 64 * 1024];
            loop {
                if cancel.is_some_and(|flag| flag.load(Ordering::Relaxed)) {
                    return Err(io::ErrorKind::Interrupted.into());
                }
                let size = source.read(&mut buffer)?;
                if size == 0 {
                    return Ok(());
                }
                output.write_all(&buffer[..size])?;
            }
        })
    }
}

pub(crate) struct Publisher<'a> {
    flatten: bool,
    overwrite: bool,
    cancel: Option<&'a AtomicBool>,
    used_names: HashSet<String>,
    pub(crate) extracted_files: Vec<String>,
    pub(crate) skipped_count: usize,
}

impl<'a> Publisher<'a> {
    pub(crate) fn new(flatten: bool, overwrite: bool, cancel: Option<&'a AtomicBool>) -> Self {
        Self {
            flatten,
            overwrite,
            cancel,
            used_names: HashSet::new(),
            extracted_files: Vec::new(),
            skipped_count: 0,
        }
    }

    pub(crate) fn walk(&mut self, staging: &Path, dest: &Directory) -> io::Result<()> {
        let mut entries = std::fs::read_dir(staging)?.collect::<io::Result<Vec<_>>>()?;
        entries.sort_by_key(|entry| entry.file_name());
        for entry in entries {
            if self.cancel.is_some_and(|flag| flag.load(Ordering::Relaxed)) {
                return Err(io::ErrorKind::Interrupted.into());
            }
            let file_type = entry.file_type()?;
            let name = entry.file_name();
            if file_type.is_dir() {
                if self.flatten {
                    self.walk(&entry.path(), dest)?;
                } else {
                    let subdirectory = dest.child(&name, false)?;
                    self.walk(&entry.path(), &subdirectory)?;
                }
            } else if file_type.is_file() {
                let name = if self.flatten {
                    self.flat_name(&name)
                } else {
                    name
                };
                if dest.publish(&entry.path(), &name, self.overwrite, self.cancel)? {
                    self.extracted_files
                        .push(dest.path().join(name).to_string_lossy().into_owned());
                } else {
                    self.skipped_count += 1;
                }
            }
        }
        Ok(())
    }

    fn flat_name(&mut self, name: &OsStr) -> std::ffi::OsString {
        let raw = name.to_string_lossy();
        if self.used_names.insert(raw.to_ascii_lowercase()) {
            return name.to_owned();
        }
        let path = Path::new(name);
        let stem = path.file_stem().unwrap_or(name).to_string_lossy();
        let extension = path
            .extension()
            .map(|ext| format!(".{}", ext.to_string_lossy()))
            .unwrap_or_default();
        for index in 1.. {
            let next = format!("{stem}_{index}{extension}");
            if self.used_names.insert(next.to_ascii_lowercase()) {
                return next.into();
            }
        }
        unreachable!()
    }
}

#[cfg(unix)]
mod unix {
    use super::*;
    use std::ffi::{CStr, CString};
    use std::os::fd::{AsRawFd, FromRawFd, RawFd};
    use std::os::unix::ffi::OsStrExt;
    use std::path::Component;

    #[cfg(any(target_os = "linux", target_os = "android"))]
    const SEARCH_DIRECTORY: i32 = libc::O_PATH;
    #[cfg(not(any(target_os = "linux", target_os = "android")))]
    const SEARCH_DIRECTORY: i32 = libc::O_RDONLY;
    const DIRECTORY: i32 =
        SEARCH_DIRECTORY | libc::O_DIRECTORY | libc::O_NOFOLLOW | libc::O_CLOEXEC;
    const CREATE: i32 =
        libc::O_WRONLY | libc::O_CREAT | libc::O_EXCL | libc::O_NOFOLLOW | libc::O_CLOEXEC;

    fn name(value: &OsStr) -> io::Result<CString> {
        CString::new(value.as_bytes()).map_err(|_| io::ErrorKind::InvalidInput.into())
    }

    fn status(result: i32) -> io::Result<()> {
        if result < 0 {
            Err(io::Error::last_os_error())
        } else {
            Ok(())
        }
    }

    fn open_at(fd: RawFd, path: &CStr, flags: i32, mode: libc::mode_t) -> io::Result<File> {
        // openat returns an owned descriptor on success.
        let result = unsafe { libc::openat(fd, path.as_ptr(), flags, mode as libc::c_uint) };
        status(result)?;
        Ok(unsafe { File::from_raw_fd(result) })
    }

    pub(super) struct Directory(File);

    impl Directory {
        pub(super) fn open(path: &Path) -> io::Result<Self> {
            if unsafe { libc::geteuid() == 0 } {
                Self::walk(path, true)
            } else {
                Self::open_unprivileged_anchored(path)
            }
        }

        /// On Android, SELinux denies `untrusted_app` from calling `open(O_PATH)` on high-level
        /// system ancestors such as `/data/user` or `/storage/emulated` even when the app owns a
        /// deeper subdirectory. Anchor at the deepest existing directory with `O_NOFOLLOW`, then
        /// create/traverse all remaining child components safely via `openat`.
        fn open_unprivileged_anchored(path: &Path) -> io::Result<Self> {
            if !path.is_absolute() {
                return Err(io::ErrorKind::InvalidInput.into());
            }
            let mut trailing = Vec::new();
            let mut current = path;
            loop {
                match open_at(libc::AT_FDCWD, &name(current.as_os_str())?, DIRECTORY, 0) {
                    Ok(fd) => {
                        let mut dir = Self(fd);
                        for part in trailing.into_iter().rev() {
                            dir = dir.child(part, false)?;
                        }
                        return Ok(dir);
                    }
                    Err(err) if err.kind() == io::ErrorKind::NotFound => {
                        let part = current.file_name().ok_or(err)?;
                        trailing.push(part);
                        current = current.parent().ok_or(io::ErrorKind::NotFound)?;
                    }
                    Err(err) => return Err(err),
                }
            }
        }

        fn walk(path: &Path, create: bool) -> io::Result<Self> {
            if !path.is_absolute() {
                return Err(io::ErrorKind::InvalidInput.into());
            }
            let mut directory = Self(open_at(libc::AT_FDCWD, c"/", DIRECTORY, 0)?);
            for component in path.components() {
                match component {
                    Component::RootDir => {}
                    Component::Normal(part) if create => {
                        directory = directory.child(part, false)?
                    }
                    Component::Normal(part) => {
                        directory = Self(open_at(
                            directory.0.as_raw_fd(),
                            &name(part)?,
                            DIRECTORY,
                            0,
                        )?);
                    }
                    _ => return Err(io::ErrorKind::InvalidInput.into()),
                }
            }
            Ok(directory)
        }

        pub(super) fn child(&self, part: &OsStr, exclusive: bool) -> io::Result<Self> {
            let part = name(part)?;
            let fd = self.0.as_raw_fd();
            if !exclusive {
                match open_at(fd, &part, DIRECTORY, 0) {
                    Ok(directory) => return Ok(Self(directory)),
                    Err(error) if error.kind() == io::ErrorKind::NotFound => {}
                    Err(error) => return Err(error),
                }
            }
            match status(unsafe { libc::mkdirat(fd, part.as_ptr(), 0o777) }) {
                Err(error) if !exclusive && error.kind() == io::ErrorKind::AlreadyExists => {}
                result => result?,
            }
            open_at(fd, &part, DIRECTORY, 0).map(Self)
        }

        fn metadata(&self, target: &CStr) -> io::Result<Option<libc::stat>> {
            let mut info = std::mem::MaybeUninit::<libc::stat>::uninit();
            match status(unsafe {
                libc::fstatat(
                    self.0.as_raw_fd(),
                    target.as_ptr(),
                    info.as_mut_ptr(),
                    libc::AT_SYMLINK_NOFOLLOW,
                )
            }) {
                Ok(()) => Ok(Some(unsafe { info.assume_init() })),
                Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(None),
                Err(error) => Err(error),
            }
        }

        fn target_exists(&self, target: &CStr) -> io::Result<bool> {
            match self.metadata(target)? {
                Some(info) if info.st_mode & libc::S_IFMT == libc::S_IFREG => Ok(true),
                Some(_) => Err(io::Error::new(
                    io::ErrorKind::InvalidInput,
                    "Invalid extraction target",
                )),
                None => Ok(false),
            }
        }

        fn owns_entry(&self, name: &CStr, file: &File) -> bool {
            use std::os::unix::fs::MetadataExt;
            match (self.metadata(name), file.metadata()) {
                (Ok(Some(entry)), Ok(own)) => {
                    // stat field widths vary across Unix targets.
                    #[allow(clippy::unnecessary_cast)]
                    let same_inode =
                        own.ino() == entry.st_ino as u64 && own.dev() == entry.st_dev as u64;
                    same_inode
                }
                _ => false,
            }
        }

        fn unlink_owned(&self, name: &CStr, file: &File) {
            if self.owns_entry(name, file) {
                unsafe { libc::unlinkat(self.0.as_raw_fd(), name.as_ptr(), 0) };
            }
        }

        pub(super) fn publish(
            &self,
            target: &OsStr,
            overwrite: bool,
            copy: impl FnOnce(&mut File) -> io::Result<()>,
        ) -> io::Result<bool> {
            let target = name(target)?;
            let fd = self.0.as_raw_fd();
            if !overwrite && self.target_exists(&target)? {
                return Ok(false);
            }
            if !overwrite {
                let mut file = match open_at(fd, &target, CREATE, 0o666) {
                    Ok(file) => file,
                    Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {
                        self.target_exists(&target)?;
                        return Ok(false);
                    }
                    Err(error) => return Err(error),
                };
                return copy(&mut file)
                    .map(|()| true)
                    .inspect_err(|_| self.unlink_owned(&target, &file));
            }
            self.target_exists(&target)?;
            let (temp, mut file) = loop {
                let mut random = [0; 16];
                File::open("/dev/urandom")?.read_exact(&mut random)?;
                let id = u128::from_ne_bytes(random);
                let temp = CString::new(format!(".repkg-{id:032x}.tmp")).unwrap();
                match open_at(fd, &temp, CREATE, 0o666) {
                    Ok(file) => break (temp, file),
                    Err(error) if error.kind() == io::ErrorKind::AlreadyExists => continue,
                    Err(error) => return Err(error),
                }
            };
            let result = copy(&mut file).and_then(|()| {
                self.target_exists(&target)?;
                if !self.owns_entry(&temp, &file) {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidInput,
                        "Temporary output was replaced",
                    ));
                }
                // renameat replaces the directory entry and never follows a destination symlink.
                status(unsafe { libc::renameat(fd, temp.as_ptr(), fd, target.as_ptr()) })
            });
            if result.is_err() {
                self.unlink_owned(&temp, &file);
            }
            result.map(|()| true)
        }
    }

    pub(crate) fn open_source(path: &Path) -> io::Result<File> {
        let file = if unsafe { libc::geteuid() == 0 } {
            let parent = path.parent().ok_or(io::ErrorKind::InvalidInput)?;
            let file_name = path.file_name().ok_or(io::ErrorKind::InvalidInput)?;
            let directory = Directory::walk(parent, false)?;
            open_at(
                directory.0.as_raw_fd(),
                &name(file_name)?,
                libc::O_RDONLY | libc::O_NONBLOCK | libc::O_NOFOLLOW | libc::O_CLOEXEC,
                0,
            )?
        } else {
            // Unprivileged Android app processes run in an isolated mount namespace where walking
            // from `/` with `O_PATH | O_NOFOLLOW` fails on OS ancestors (`/data/user/0`, `/sdcard`).
            // Opening the path directly with `O_NOFOLLOW` still strictly rejects a symlink target.
            open_at(
                libc::AT_FDCWD,
                &name(path.as_os_str())?,
                libc::O_RDONLY | libc::O_NONBLOCK | libc::O_NOFOLLOW | libc::O_CLOEXEC,
                0,
            )?
        };
        if !file.metadata()?.is_file() {
            return Err(io::ErrorKind::InvalidInput.into());
        }
        Ok(file)
    }
}

#[cfg(not(unix))]
mod portable {
    use super::*;

    pub(super) struct Directory(PathBuf);

    impl Directory {
        pub(super) fn open(path: &Path) -> io::Result<Self> {
            if !path.is_absolute() {
                return Err(io::ErrorKind::InvalidInput.into());
            }
            for component in path.ancestors().collect::<Vec<_>>().into_iter().rev() {
                if component.as_os_str().is_empty() {
                    continue;
                }
                match fs::symlink_metadata(component) {
                    Ok(info) if info.is_dir() => {}
                    Ok(_) => return Err(io::ErrorKind::InvalidInput.into()),
                    Err(error) if error.kind() == io::ErrorKind::NotFound => {
                        fs::create_dir(component)?
                    }
                    Err(error) => return Err(error),
                }
            }
            Ok(Self(path.to_owned()))
        }

        pub(super) fn child(&self, name: &OsStr, exclusive: bool) -> io::Result<Self> {
            let path = self.0.join(name);
            if exclusive {
                fs::create_dir(&path)?;
            }
            Self::open(&path)
        }

        pub(super) fn publish(
            &self,
            name: &OsStr,
            overwrite: bool,
            copy: impl FnOnce(&mut File) -> io::Result<()>,
        ) -> io::Result<bool> {
            let target = self.0.join(name);
            match fs::symlink_metadata(&target) {
                Ok(info) if !info.is_file() => return Err(io::ErrorKind::InvalidInput.into()),
                Ok(_) if !overwrite => return Ok(false),
                Ok(_) => {}
                Err(error) if error.kind() == io::ErrorKind::NotFound => {}
                Err(error) => return Err(error),
            }
            let mut temp = tempfile::NamedTempFile::new_in(&self.0)?;
            copy(temp.as_file_mut())?;
            if overwrite {
                temp.persist(target).map(|_| true).map_err(|err| err.error)
            } else {
                match temp.persist_noclobber(target) {
                    Ok(_) => Ok(true),
                    Err(err) if err.error.kind() == io::ErrorKind::AlreadyExists => Ok(false),
                    Err(err) => Err(err.error),
                }
            }
        }
    }

    pub(crate) fn open_source(path: &Path) -> io::Result<File> {
        if !fs::symlink_metadata(path)?.is_file() {
            return Err(io::ErrorKind::InvalidInput.into());
        }
        File::open(path)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    #[test]
    fn publish_preserves_existing_output_when_skipped_or_cancelled() {
        let temp = tempfile::tempdir().unwrap();
        let source = temp.path().join("staged");
        let dir = Directory::open(&temp.path().join("out")).unwrap();
        let target = dir.path().join("asset.txt");
        fs::write(&source, b"new bytes").unwrap();
        fs::write(&target, b"existing bytes").unwrap();
        let name = OsStr::new("asset.txt");

        assert!(!dir.publish(&source, name, false, None).unwrap());
        let cancelled = AtomicBool::new(true);
        let error = dir
            .publish(&source, name, true, Some(&cancelled))
            .unwrap_err();
        assert_eq!(error.kind(), io::ErrorKind::Interrupted);
        assert_eq!(fs::read(&target).unwrap(), b"existing bytes");
        assert_eq!(fs::read_dir(dir.path()).unwrap().count(), 1);

        assert!(dir.publish(&source, name, true, None).unwrap());
        assert_eq!(fs::read(&target).unwrap(), b"new bytes");
    }

    #[test]
    fn competing_non_overwrite_publishers_commit_only_one_payload() {
        let temp = tempfile::tempdir().unwrap();
        let root = Directory::open(&temp.path().join("out")).unwrap();
        let first = temp.path().join("first");
        let second = temp.path().join("second");
        fs::write(&first, b"first").unwrap();
        fs::write(&second, b"second").unwrap();
        let name = OsStr::new("file.txt");
        let gate = std::sync::Barrier::new(2);
        let (a, b) = std::thread::scope(|scope| {
            let a = scope.spawn(|| {
                gate.wait();
                root.publish(&first, name, false, None).unwrap()
            });
            let b = scope.spawn(|| {
                gate.wait();
                root.publish(&second, name, false, None).unwrap()
            });
            (a.join().unwrap(), b.join().unwrap())
        });
        assert_ne!(a, b);
        assert_eq!(
            fs::read(root.path().join(name)).unwrap(),
            if a {
                b"first".as_slice()
            } else {
                b"second".as_slice()
            }
        );
    }

    #[cfg(unix)]
    #[test]
    fn directory_and_target_symlinks_cannot_redirect_publish() {
        use std::os::unix::fs::symlink;

        let temp = tempfile::tempdir().unwrap();
        let outside = temp.path().join("outside");
        fs::create_dir(&outside).unwrap();
        let sentinel = outside.join("asset");
        fs::write(&sentinel, b"unchanged").unwrap();
        let root_path = temp.path().join("out");
        let root = Directory::open(&root_path).unwrap();
        let source = temp.path().join("staged");
        fs::write(&source, b"replacement").unwrap();
        symlink(&outside, root.path().join("linked-dir")).unwrap();
        symlink(&sentinel, root.path().join("linked-file")).unwrap();

        assert!(Directory::open(&root_path.join("linked-dir")).is_err());
        assert!(root.child(OsStr::new("linked-dir"), false).is_err());
        for overwrite in [false, true] {
            assert!(root
                .publish(&source, OsStr::new("linked-file"), overwrite, None)
                .is_err());
        }
        assert_eq!(fs::read(&sentinel).unwrap(), b"unchanged");
        assert!(fs::symlink_metadata(root.path().join("linked-file"))
            .unwrap()
            .file_type()
            .is_symlink());
    }
}
