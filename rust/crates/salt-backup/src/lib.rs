//! Versioned ZIP64 archives, optionally wrapped in an authenticated age stream.
use age::{secrecy::SecretString, Decryptor, Encryptor};
use salt_types::{
    new_ulid, BackupEntryMeta, BackupManifest, BackupVerifyResult, SaltError, SaltResult,
    BACKUP_FORMAT_VERSION, VAULT_FORMAT_VERSION,
};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::{
    atomic::{AtomicBool, Ordering},
    Arc,
};
use zip::{
    write::{SimpleFileOptions, StreamWriter},
    CompressionMethod, ZipArchive, ZipWriter,
};

#[derive(Debug, Clone, Copy)]
pub struct BackupLimits {
    pub max_entry_bytes: u64,
    pub max_total_bytes: u64,
    pub max_entries: usize,
}
impl Default for BackupLimits {
    fn default() -> Self {
        Self {
            max_entry_bytes: 2 << 30,
            max_total_bytes: 16 << 30,
            max_entries: 100_000,
        }
    }
}

pub struct BackupTempDir {
    path: PathBuf,
    owner: Option<File>,
    #[cfg(windows)]
    owner_lock_path: Option<PathBuf>,
}

fn is_cross_device_error(error: &io::Error) -> bool {
    if error.kind() == io::ErrorKind::CrossesDevices {
        return true;
    }
    #[cfg(unix)]
    {
        error.raw_os_error() == Some(18) // EXDEV
    }
    #[cfg(windows)]
    {
        error.raw_os_error() == Some(17) // ERROR_NOT_SAME_DEVICE
    }
    #[cfg(not(any(unix, windows)))]
    {
        false
    }
}

#[cfg(windows)]
fn sibling_owner_lock_path(dir: &Path) -> Option<PathBuf> {
    let parent = dir.parent()?;
    let name = dir.file_name()?.to_string_lossy();
    Some(parent.join(format!(".{name}.owner.lock")))
}

fn rename_with_retry(from: &Path, to: &Path) -> io::Result<()> {
    #[cfg(windows)]
    {
        let mut last_err = None;
        for attempt in 0..5 {
            match fs::rename(from, to) {
                Ok(()) => return Ok(()),
                Err(err)
                    if err.kind() == io::ErrorKind::PermissionDenied
                        || matches!(err.raw_os_error(), Some(5) | Some(32) | Some(33)) =>
                {
                    last_err = Some(err);
                    std::thread::sleep(std::time::Duration::from_millis(20 * (attempt + 1)));
                }
                Err(err) => return Err(err),
            }
        }
        Err(last_err.unwrap_or_else(|| io::Error::new(io::ErrorKind::PermissionDenied, "rename failed")))
    }
    #[cfg(not(windows))]
    {
        fs::rename(from, to)
    }
}

impl BackupTempDir {
    pub fn new(parent: impl AsRef<Path>, prefix: &str) -> SaltResult<Self> {
        if prefix.is_empty() || prefix.contains(['/', '\\']) {
            return Err(SaltError::InvalidInput(
                "Invalid temporary directory prefix".into(),
            ));
        }
        let id = new_ulid();
        let path = parent.as_ref().join(format!("{prefix}{id}"));
        let creating = parent
            .as_ref()
            .join(format!(".creating-saltnote-temp-{id}"));
        #[cfg(unix)]
        let mut builder = fs::DirBuilder::new();
        #[cfg(not(unix))]
        let builder = fs::DirBuilder::new();
        #[cfg(unix)]
        {
            use std::os::unix::fs::DirBuilderExt;
            builder.mode(0o700);
        }
        #[cfg(windows)]
        let (owner, owner_lock_path) = {
            // Keep the owner lock outside the temp directory on Windows so the handle stays
            // continuously locked across directory creation, rename, and cross-device copy.
            let lock_path = sibling_owner_lock_path(&path).ok_or_else(|| {
                SaltError::InvalidInput("Invalid temporary directory path".into())
            })?;
            let owner = OpenOptions::new()
                .read(true)
                .write(true)
                .create_new(true)
                .open(&lock_path)
                .and_then(|file| {
                    file.lock()?;
                    Ok(file)
                })
                .map_err(write_error)?;
            if let Err(error) = builder.create(&creating) {
                drop(owner);
                let _ = fs::remove_file(&lock_path);
                return Err(write_error(error));
            }
            if let Err(error) = rename_with_retry(&creating, &path) {
                let _ = fs::remove_dir_all(&creating);
                drop(owner);
                let _ = fs::remove_file(&lock_path);
                return Err(write_error(error));
            }
            (owner, Some(lock_path))
        };
        #[cfg(not(windows))]
        let owner = {
            builder.create(&creating).map_err(write_error)?;
            let owner = match OpenOptions::new()
                .read(true)
                .write(true)
                .create_new(true)
                .open(creating.join(".owner.lock"))
                .and_then(|file| {
                    file.lock()?;
                    Ok(file)
                }) {
                Ok(file) => file,
                Err(error) => {
                    let _ = fs::remove_dir_all(&creating);
                    return Err(write_error(error));
                }
            };
            if let Err(error) = fs::rename(&creating, &path) {
                drop(owner);
                let _ = fs::remove_dir_all(&creating);
                return Err(write_error(error));
            }
            owner
        };
        Ok(Self {
            path,
            owner: Some(owner),
            #[cfg(windows)]
            owner_lock_path,
        })
    }
    pub fn path(&self) -> &Path {
        &self.path
    }
    fn release_owner_lock(&mut self) {
        drop(self.owner.take());
        #[cfg(windows)]
        if let Some(lock_path) = self.owner_lock_path.take() {
            let _ = fs::remove_file(lock_path);
        }
    }
    pub fn activate(&mut self, target: &Path) -> SaltResult<()> {
        let empty_target = target.exists();
        if empty_target {
            if !target.is_dir() || fs::read_dir(target).map_err(write_error)?.next().is_some() {
                return Err(SaltError::InvalidInput(
                    "Activation destination is not empty".into(),
                ));
            }
            fs::remove_dir(target).map_err(write_error)?;
        }
        if let Err(error) = rename_with_retry(&self.path, target) {
            if is_cross_device_error(&error) {
                let xdev_result = (|| -> SaltResult<()> {
                    let parent = target.parent().ok_or_else(|| write_error(&error))?;
                    let mut fallback = Self::new(parent, ".saltnote-xdev-")?;
                    copy_dir_recursive(&self.path, fallback.path())?;
                    fallback.activate(target)?;
                    Ok(())
                })();
                match xdev_result {
                    Ok(()) => {
                        let old = std::mem::take(&mut self.path);
                        let _ = remove_temp_dir(&old);
                        self.release_owner_lock();
                        return Ok(());
                    }
                    Err(xdev_err) => {
                        if empty_target {
                            let _ = fs::create_dir(target);
                        }
                        return Err(xdev_err);
                    }
                }
            }
            if empty_target {
                let _ = fs::create_dir(target);
            }
            return Err(write_error(error));
        }
        self.release_owner_lock();
        let _ = fs::remove_file(target.join(".owner.lock"));
        self.path.clear();
        Ok(())
    }
    pub fn persist(mut self) -> PathBuf {
        self.release_owner_lock();
        let _ = fs::remove_file(self.path.join(".owner.lock"));
        std::mem::take(&mut self.path)
    }
}
impl Drop for BackupTempDir {
    fn drop(&mut self) {
        if !self.path.as_os_str().is_empty() {
            let _ = remove_temp_dir(&self.path);
        }
        self.release_owner_lock();
    }
}

fn copy_dir_recursive(src: &Path, dst: &Path) -> SaltResult<()> {
    for entry in fs::read_dir(src).map_err(write_error)? {
        let entry = entry.map_err(write_error)?;
        let name = entry.file_name();
        if name == ".owner.lock" {
            continue;
        }
        let from = entry.path();
        let to = dst.join(&name);
        let ty = entry.file_type().map_err(write_error)?;
        if ty.is_dir() {
            fs::create_dir_all(&to).map_err(write_error)?;
            copy_dir_recursive(&from, &to)?;
        } else if ty.is_file() {
            let mut src = File::open(&from).map_err(write_error)?;
            let mut dst = File::create(&to).map_err(write_error)?;
            io::copy(&mut src, &mut dst).map_err(write_error)?;
            dst.sync_all().map_err(write_error)?;
        }
    }
    Ok(())
}

fn remove_temp_dir(path: &Path) -> io::Result<()> {
    #[cfg(windows)]
    {
        for entry in fs::read_dir(path)? {
            let entry = entry?;
            let ty = entry.file_type()?;
            if ty.is_dir() {
                remove_temp_dir(&entry.path())?;
            } else if ty.is_file() {
                let mut perms = entry.metadata()?.permissions();
                if perms.readonly() {
                    perms.set_readonly(false);
                    fs::set_permissions(entry.path(), perms)?;
                }
            }
        }
    }
    fs::remove_dir_all(path)
}

/// Call on startup, while no operations using this temporary prefix are running.
pub fn cleanup_stale_temps(parent: impl AsRef<Path>, prefix: &str) -> SaltResult<()> {
    if prefix.is_empty() || prefix.contains(['/', '\\']) {
        return Err(SaltError::InvalidInput(
            "Invalid temporary directory prefix".into(),
        ));
    }
    for entry in fs::read_dir(parent).map_err(write_error)? {
        let entry = entry.map_err(write_error)?;
        if entry.file_type().map_err(write_error)?.is_dir()
            && entry
                .file_name()
                .to_str()
                .is_some_and(|n| n.starts_with(prefix))
        {
            #[cfg(windows)]
            let sibling_lock = sibling_owner_lock_path(&entry.path());
            #[cfg(windows)]
            if let Some(ref lock_path) = sibling_lock {
                if lock_path.exists() {
                    let file = match OpenOptions::new().read(true).write(true).open(lock_path) {
                        Ok(file) => file,
                        Err(error) if error.kind() == io::ErrorKind::NotFound => continue,
                        Err(_) => continue,
                    };
                    if file.try_lock().is_err() {
                        continue;
                    }
                    drop(file);
                }
            }
            let owner = entry.path().join(".owner.lock");
            // A live writer owns this lock. An abandoned directory is safe to remove.
            if owner.exists() {
                let file = match OpenOptions::new().read(true).write(true).open(&owner) {
                    Ok(file) => file,
                    Err(error) if error.kind() == io::ErrorKind::NotFound => continue,
                    Err(error) => return Err(write_error(error)),
                };
                if file.try_lock().is_err() {
                    continue;
                }
                drop(file);
            }
            remove_temp_dir(&entry.path()).map_err(write_error)?;
            #[cfg(windows)]
            if let Some(lock_path) = sibling_lock {
                let _ = fs::remove_file(lock_path);
            }
        }
    }
    Ok(())
}

fn write_error(e: impl std::fmt::Display) -> SaltError {
    SaltError::WriteFailed(e.to_string())
}
fn invalid(e: impl std::fmt::Display) -> SaltError {
    SaltError::VerificationFailed(e.to_string())
}

pub fn check_cancel(flag: &AtomicBool) -> SaltResult<()> {
    if flag.load(Ordering::Acquire) {
        Err(SaltError::Cancelled)
    } else {
        Ok(())
    }
}

pub fn validate_entry_name(name: &str) -> SaltResult<()> {
    if name.is_empty()
        || name.len() > 4096
        || name.contains(['\\', ':', '\0'])
        || name
            .split('/')
            .any(|p| p.is_empty() || p == "." || p == ".." || p.chars().any(char::is_control))
    {
        return Err(invalid("Unsafe archive entry path"));
    }
    Ok(())
}

enum Output<W: Write> {
    Plain(W),
    Encrypted(age::stream::StreamWriter<W>),
}
impl<W: Write> Write for Output<W> {
    fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
        match self {
            Self::Plain(w) => w.write(bytes),
            Self::Encrypted(w) => w.write(bytes),
        }
    }
    fn flush(&mut self) -> io::Result<()> {
        match self {
            Self::Plain(w) => w.flush(),
            Self::Encrypted(w) => w.flush(),
        }
    }
}

pub struct BackupArchiveWriter<W: Write> {
    zip: ZipWriter<StreamWriter<Output<W>>>,
    entries: Vec<BackupEntryMeta>,
    names: BTreeSet<String>,
    compress: bool,
    limits: BackupLimits,
    total: u64,
    cancel: Arc<AtomicBool>,
    failed: bool,
}
impl<W: Write> BackupArchiveWriter<W> {
    pub fn new(
        output: W,
        passphrase: Option<&str>,
        compress: bool,
        limits: BackupLimits,
        cancel: Arc<AtomicBool>,
    ) -> SaltResult<Self> {
        check_cancel(&cancel)?;
        let output = match passphrase {
            Some(password) if !password.is_empty() => Output::Encrypted(
                Encryptor::with_user_passphrase(SecretString::from(password.to_owned()))
                    .wrap_output(output)
                    .map_err(write_error)?,
            ),
            Some(_) => return Err(SaltError::InvalidInput("Empty passphrase".into())),
            None => Output::Plain(output),
        };
        Ok(Self {
            zip: ZipWriter::new_stream(output),
            entries: Vec::new(),
            names: BTreeSet::new(),
            compress,
            limits,
            total: 0,
            cancel,
            failed: false,
        })
    }
    fn options(&self) -> SimpleFileOptions {
        SimpleFileOptions::default()
            .large_file(true)
            .unix_permissions(0o600)
            .compression_method(if self.compress {
                CompressionMethod::Deflated
            } else {
                CompressionMethod::Stored
            })
    }
    pub fn add_entry(
        &mut self,
        name: &str,
        reader: &mut dyn Read,
        required: bool,
    ) -> SaltResult<BackupEntryMeta> {
        if self.failed {
            return Err(write_error("Previous entry failed"));
        }
        self.failed = true;
        check_cancel(&self.cancel)?;
        validate_entry_name(name)?;
        if name.eq_ignore_ascii_case("manifest.json")
            || !self.names.insert(name.to_ascii_lowercase())
            || self.entries.len() + 1 >= self.limits.max_entries
        {
            return Err(invalid("Duplicate, reserved, or excessive archive entries"));
        }
        self.zip
            .start_file(name, self.options())
            .map_err(write_error)?;
        let mut hash = Sha256::new();
        let mut size = 0;
        let mut buf = [0u8; 64 * 1024];
        loop {
            check_cancel(&self.cancel)?;
            let n = reader.read(&mut buf).map_err(write_error)?;
            if n == 0 {
                break;
            }
            size += n as u64;
            self.total += n as u64;
            if size > self.limits.max_entry_bytes || self.total > self.limits.max_total_bytes {
                return Err(invalid("Archive size limit exceeded"));
            }
            hash.update(&buf[..n]);
            self.zip.write_all(&buf[..n]).map_err(write_error)?;
        }
        let entry = BackupEntryMeta {
            path: name.into(),
            size_bytes: size,
            sha256: hex::encode(hash.finalize()),
            required,
        };
        self.entries.push(entry.clone());
        self.failed = false;
        Ok(entry)
    }
    pub fn add_bytes(
        &mut self,
        name: &str,
        bytes: &[u8],
        required: bool,
    ) -> SaltResult<BackupEntryMeta> {
        self.add_entry(name, &mut &bytes[..], required)
    }
    pub fn finish(mut self, mut manifest: BackupManifest) -> SaltResult<(W, BackupManifest)> {
        check_cancel(&self.cancel)?;
        if self.failed {
            return Err(write_error("Previous entry failed"));
        }
        manifest.entries = std::mem::take(&mut self.entries);
        let bytes = serde_json::to_vec(&manifest).map_err(write_error)?;
        if bytes.len() as u64 > self.limits.max_entry_bytes.min(64 * 1024 * 1024)
            || self.total.saturating_add(bytes.len() as u64) > self.limits.max_total_bytes
            || self.limits.max_entries == 0
        {
            return Err(invalid("Manifest exceeds archive limits"));
        }
        self.zip
            .start_file("manifest.json", self.options())
            .map_err(write_error)?;
        self.zip.write_all(&bytes).map_err(write_error)?;
        let mut output = match self.zip.finish().map_err(write_error)?.into_inner() {
            Output::Plain(w) => w,
            Output::Encrypted(w) => w.finish().map_err(write_error)?,
        };
        output.flush().map_err(write_error)?;
        Ok((output, manifest))
    }
}

pub fn sha256_reader(reader: &mut dyn Read) -> SaltResult<(u64, String)> {
    let mut hash = Sha256::new();
    let mut size = 0;
    let mut buf = [0; 64 * 1024];
    loop {
        let n = reader.read(&mut buf).map_err(invalid)?;
        if n == 0 {
            break;
        }
        size += n as u64;
        hash.update(&buf[..n]);
    }
    Ok((size, hex::encode(hash.finalize())))
}

fn copy_bounded(
    reader: &mut dyn Read,
    writer: &mut dyn Write,
    limit: u64,
    cancel: &AtomicBool,
) -> SaltResult<(u64, String)> {
    let mut size = 0u64;
    let mut hash = Sha256::new();
    let mut buffer = [0; 64 * 1024];
    loop {
        check_cancel(cancel)?;
        let count = reader.read(&mut buffer).map_err(invalid)?;
        if count == 0 {
            break;
        }
        size = size
            .checked_add(count as u64)
            .ok_or_else(|| invalid("Size overflow"))?;
        if size > limit {
            return Err(invalid("Archive size limit exceeded"));
        }
        hash.update(&buffer[..count]);
        writer.write_all(&buffer[..count]).map_err(write_error)?;
    }
    Ok((size, hex::encode(hash.finalize())))
}

// Read the terminal directory count before asking zip to allocate entry metadata.
// ZIP64 is required when the 16/32-bit fields are saturated.
fn check_directory_bounds(file: &mut File, limits: BackupLimits) -> SaltResult<()> {
    let length = file.metadata().map_err(invalid)?.len();
    let tail_len = length.min(65_557);
    file.seek(SeekFrom::End(-(tail_len as i64)))
        .map_err(invalid)?;
    let mut tail = vec![0; tail_len as usize];
    file.read_exact(&mut tail).map_err(invalid)?;
    let u16_at = |b: &[u8], n: usize| u16::from_le_bytes(b[n..n + 2].try_into().unwrap());
    let u32_at = |b: &[u8], n: usize| u32::from_le_bytes(b[n..n + 4].try_into().unwrap());
    let u64_at = |b: &[u8], n: usize| u64::from_le_bytes(b[n..n + 8].try_into().unwrap());
    let pos = (0..tail.len().saturating_sub(21))
        .rev()
        .find(|&i| {
            &tail[i..i + 4] == b"PK\x05\x06"
                && i + 22 + u16_at(&tail, i + 20) as usize == tail.len()
        })
        .ok_or_else(|| invalid("Missing terminal ZIP directory record"))?;
    let end = &tail[pos..];
    if u16_at(end, 4) != 0 || u16_at(end, 6) != 0 || u16_at(end, 8) != u16_at(end, 10) {
        return Err(invalid("Multi-disk archives are unsupported"));
    }
    let mut count = u16_at(end, 10) as u64;
    let mut size = u32_at(end, 12) as u64;
    let mut offset = u32_at(end, 16) as u64;
    let mut directory_end = length - tail_len + pos as u64;
    if directory_end >= 20 {
        file.seek(SeekFrom::Start(directory_end - 20))
            .map_err(invalid)?;
        let mut locator = [0; 20];
        file.read_exact(&mut locator).map_err(invalid)?;
        if &locator[..4] == b"PK\x06\x07" {
            let zip64_pos = u64_at(&locator, 8);
            if u32_at(&locator, 4) != 0
                || u32_at(&locator, 16) != 1
                || zip64_pos
                    .checked_add(56)
                    .is_none_or(|v| v > directory_end - 20)
            {
                return Err(invalid("Invalid ZIP64 locator"));
            }
            file.seek(SeekFrom::Start(zip64_pos)).map_err(invalid)?;
            let mut record = [0; 56];
            file.read_exact(&mut record).map_err(invalid)?;
            if &record[..4] != b"PK\x06\x06"
                || u32_at(&record, 16) != 0
                || u32_at(&record, 20) != 0
                || u64_at(&record, 24) != u64_at(&record, 32)
            {
                return Err(invalid("Invalid ZIP64 directory"));
            }
            count = u64_at(&record, 32);
            size = u64_at(&record, 40);
            offset = u64_at(&record, 48);
            directory_end = zip64_pos;
        } else if count == u16::MAX as u64 || size == u32::MAX as u64 || offset == u32::MAX as u64 {
            return Err(invalid("Missing ZIP64 directory"));
        }
    }
    if count > limits.max_entries as u64
        || size < count.saturating_mul(46)
        || size > count.saturating_mul(8192)
        || offset.checked_add(size) != Some(directory_end)
    {
        return Err(invalid("ZIP directory exceeds bounds"));
    }
    file.seek(SeekFrom::Start(0)).map_err(invalid)?;
    Ok(())
}

/// Verify all files and authenticate the entire age stream before exposing entries.
pub fn verify_backup_archive(
    path: impl AsRef<Path>,
    passphrase: Option<&str>,
    limits: BackupLimits,
    cancel: &AtomicBool,
) -> SaltResult<BackupVerifyResult> {
    extract_backup_archive(path, passphrase, limits, cancel, |_, _| Ok(()))
}

pub fn extract_backup_archive(
    path: impl AsRef<Path>,
    passphrase: Option<&str>,
    limits: BackupLimits,
    cancel: &AtomicBool,
    mut on_entry: impl FnMut(&BackupEntryMeta, &mut dyn Read) -> SaltResult<()>,
) -> SaltResult<BackupVerifyResult> {
    check_cancel(cancel)?;
    let mut input = File::open(path.as_ref()).map_err(invalid)?;
    let archive_cap = limits
        .max_total_bytes
        .saturating_add((limits.max_entries as u64).saturating_mul(4096))
        .saturating_add(1024 * 1024);
    let _ = cleanup_stale_temps(std::env::temp_dir(), "saltnote-verify-");
    let temp = BackupTempDir::new(std::env::temp_dir(), "saltnote-verify-")?;
    let mut snapshot = OpenOptions::new()
        .read(true)
        .write(true)
        .create_new(true)
        .open(temp.path().join("source"))
        .map_err(write_error)?;
    let (size, digest) = copy_bounded(&mut input, &mut snapshot, archive_cap, cancel)?;
    snapshot.seek(SeekFrom::Start(0)).map_err(invalid)?;
    let mut magic = [0; 4];
    snapshot.read_exact(&mut magic).map_err(invalid)?;
    snapshot.seek(SeekFrom::Start(0)).map_err(invalid)?;
    let encrypted = &magic != b"PK\x03\x04";
    let mut zip_file = if encrypted {
        let password = passphrase.ok_or_else(|| invalid("Passphrase required"))?;
        let identity = age::scrypt::Identity::new(SecretString::from(password.to_owned()));
        let decryptor = Decryptor::new_buffered(BufReader::new(snapshot)).map_err(invalid)?;
        let mut reader = decryptor
            .decrypt(std::iter::once(&identity as &dyn age::Identity))
            .map_err(invalid)?;
        let mut zip_file = OpenOptions::new()
            .read(true)
            .write(true)
            .create_new(true)
            .open(temp.path().join("archive.zip"))
            .map_err(write_error)?;
        copy_bounded(&mut reader, &mut zip_file, archive_cap, cancel)?;
        zip_file
    } else {
        snapshot
    };
    // Re-read the named source so path replacement is detected as well as in-place changes.
    let mut current = File::open(path.as_ref()).map_err(invalid)?;
    if copy_bounded(&mut current, &mut io::sink(), archive_cap, cancel)? != (size, digest.clone()) {
        return Err(SaltError::SourceChanged(
            "Archive changed during verification".into(),
        ));
    }
    check_directory_bounds(&mut zip_file, limits)?;
    let mut zip = ZipArchive::new(zip_file).map_err(invalid)?;
    if zip.len() > limits.max_entries || zip.has_duplicate_names() {
        return Err(invalid("Duplicate or excessive archive entries"));
    }
    zip.validate_header_consistency().map_err(invalid)?;
    let mut names = BTreeSet::new();
    let mut entries = BTreeMap::new();
    let mut total = 0u64;
    let mut manifest = None;
    for i in 0..zip.len() {
        check_cancel(cancel)?;
        let mut entry = zip.by_index(i).map_err(invalid)?;
        let name = std::str::from_utf8(entry.name_raw())
            .map_err(invalid)?
            .to_owned();
        validate_entry_name(&name)?;
        if !names.insert(name.to_ascii_lowercase())
            || !entry.is_file()
            || entry
                .unix_mode()
                .is_some_and(|m| !matches!(m & 0o170000, 0 | 0o100000))
        {
            return Err(invalid("Duplicate path or non-regular archive entry"));
        }
        let limit = limits
            .max_entry_bytes
            .min(limits.max_total_bytes.saturating_sub(total));
        let declared = entry.size();
        if declared > limit {
            return Err(invalid("Archive size limit exceeded"));
        }
        let (count, hash) = if name == "manifest.json" {
            // A manifest is small metadata, independently bounded even for large archives.
            let mut bytes = Vec::new();
            let result = copy_bounded(&mut entry, &mut bytes, limit.min(64 * 1024 * 1024), cancel)?;
            manifest = Some(serde_json::from_slice::<BackupManifest>(&bytes).map_err(invalid)?);
            result
        } else {
            copy_bounded(&mut entry, &mut io::sink(), limit, cancel)?
        };
        if count != declared {
            return Err(invalid("ZIP entry size mismatch"));
        }
        total += count;
        if name != "manifest.json" {
            entries.insert(name, (count, hash, i));
        }
    }
    for name in &names {
        for (i, _) in name.match_indices('/') {
            if names.contains(&name[..i]) {
                return Err(invalid("File and directory path collision"));
            }
        }
    }
    let manifest = manifest.ok_or_else(|| invalid("Missing manifest"))?;
    if manifest.is_complete
        && manifest
            .missing_items
            .iter()
            .any(|item| item.reason != salt_types::BackupMissingReason::LocalLinkUnbundled)
    {
        return Err(invalid(
            "Archive marked complete despite missing required items",
        ));
    }
    if manifest.format_version != BACKUP_FORMAT_VERSION
        || manifest.vault_format_version == 0
        || manifest.vault_format_version > VAULT_FORMAT_VERSION
    {
        return Err(SaltError::UnsupportedFormat(
            "Unknown backup or vault version".into(),
        ));
    }
    const COMPONENTS: &[&str] = &[
        "root",
        "pages",
        "objects",
        "portable/config",
        "portable/workflows",
        "portable/exams",
        "portable/history",
    ];
    if manifest
        .required_components
        .iter()
        .any(|c| !COMPONENTS.contains(&c.as_str()))
    {
        return Err(SaltError::UnsupportedFormat(
            "Unknown required backup component".into(),
        ));
    }
    if manifest.entries.len() != entries.len() {
        return Err(invalid("Manifest entry count mismatch"));
    }
    let mut seen = BTreeSet::new();
    for meta in &manifest.entries {
        validate_entry_name(&meta.path)?;
        if !seen.insert(&meta.path)
            || !entries
                .get(&meta.path)
                .is_some_and(|(size, hash, _)| *size == meta.size_bytes && *hash == meta.sha256)
        {
            return Err(invalid("Manifest entry mismatch"));
        }
    }
    // The archive file is an isolated temporary snapshot. All entries were checked above.
    for meta in &manifest.entries {
        check_cancel(cancel)?;
        let mut entry = zip.by_index(entries[&meta.path].2).map_err(invalid)?;
        let mut bounded = (&mut entry).take(meta.size_bytes);
        on_entry(meta, &mut bounded)?;
    }
    Ok(BackupVerifyResult {
        archive_sha256: digest,
        archive_size_bytes: size,
        encrypted,
        estimated_restore_bytes: total,
        manifest,
        warnings: Vec::new(),
    })
}

pub fn publish_archive(temp: &Path, destination: &Path) -> SaltResult<()> {
    OpenOptions::new()
        .read(true)
        .write(true)
        .open(temp)
        .and_then(|f| f.sync_all())
        .map_err(write_error)?;
    match rename_with_retry(temp, destination) {
        Ok(()) => Ok(()),
        Err(error) if is_cross_device_error(&error) => {
            let parent = destination.parent().ok_or_else(|| write_error(error))?;
            let sibling_tmp = parent.join(format!(".saltnote-archive-{}.tmp", new_ulid()));
            let copy_res = (|| -> SaltResult<()> {
                let mut src = File::open(temp).map_err(write_error)?;
                let mut dst = OpenOptions::new()
                    .create_new(true)
                    .write(true)
                    .open(&sibling_tmp)
                    .map_err(write_error)?;
                io::copy(&mut src, &mut dst).map_err(write_error)?;
                dst.sync_all().map_err(write_error)?;
                drop(dst);
                rename_with_retry(&sibling_tmp, destination).map_err(write_error)?;
                let _ = fs::remove_file(temp);
                Ok(())
            })();
            if copy_res.is_err() {
                let _ = fs::remove_file(&sibling_tmp);
            }
            copy_res
        }
        Err(error) => Err(write_error(error)),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    fn temp() -> BackupTempDir {
        BackupTempDir::new(std::env::temp_dir(), "saltnote-backup-test-").unwrap()
    }
    fn sample(passphrase: Option<&str>, data: &[u8]) -> Vec<u8> {
        let mut writer = BackupArchiveWriter::new(
            Vec::new(),
            passphrase,
            true,
            BackupLimits::default(),
            Arc::new(AtomicBool::new(false)),
        )
        .unwrap();
        writer.add_bytes("root/snapshot.loro", data, true).unwrap();
        writer.finish(BackupManifest::default()).unwrap().0
    }
    fn verify(
        bytes: &[u8],
        passphrase: Option<&str>,
        limits: BackupLimits,
    ) -> SaltResult<BackupVerifyResult> {
        let dir = temp();
        let path = dir.path().join("test.saltbackup");
        fs::write(&path, bytes).unwrap();
        verify_backup_archive(path, passphrase, limits, &AtomicBool::new(false))
    }

    #[test]
    fn plain_stream_roundtrip_and_extract() {
        let bytes = sample(None, b"portable");
        let dir = temp();
        let path = dir.path().join("archive");
        fs::write(&path, &bytes).unwrap();
        let mut extracted = Vec::new();
        let report = extract_backup_archive(
            &path,
            None,
            BackupLimits::default(),
            &AtomicBool::new(false),
            |meta, reader| {
                assert_eq!(meta.path, "root/snapshot.loro");
                reader.read_to_end(&mut extracted).map_err(invalid)?;
                Ok(())
            },
        )
        .unwrap();
        assert_eq!(extracted, b"portable");
        assert!(!report.encrypted);
        assert_eq!(report.archive_sha256, salt_types::sha256_hex(&bytes));
    }

    #[test]
    fn encrypted_roundtrip_wrong_password_and_corruption() {
        let data: Vec<_> = (0..150_000u32)
            .map(|i| (i.wrapping_mul(14671) ^ (i >> 5)) as u8)
            .collect();
        let bytes = sample(Some("correct horse"), &data);
        assert!(
            verify(&bytes, Some("correct horse"), BackupLimits::default())
                .unwrap()
                .encrypted
        );
        assert!(matches!(
            verify(&bytes, Some("wrong"), BackupLimits::default()),
            Err(SaltError::VerificationFailed(_))
        ));
        assert!(matches!(
            verify(
                &bytes[..bytes.len() - 1],
                Some("correct horse"),
                BackupLimits::default()
            ),
            Err(SaltError::VerificationFailed(_))
        ));
        let mut corrupt = bytes;
        let middle = corrupt.len() / 2;
        corrupt[middle] ^= 128;
        assert!(matches!(
            verify(&corrupt, Some("correct horse"), BackupLimits::default()),
            Err(SaltError::VerificationFailed(_))
        ));
    }

    #[test]
    fn fixed_v1_fixture() {
        for (bytes, password) in [
            (&include_bytes!("../fixtures/v1-plain.saltbackup")[..], None),
            (
                &include_bytes!("../fixtures/v1-encrypted.saltbackup")[..],
                Some("fixture-test-password"),
            ),
        ] {
            let report = verify(bytes, password, BackupLimits::default()).unwrap();
            assert_eq!(report.manifest.format_version, 1);
            assert_eq!(report.encrypted, password.is_some());
            assert_eq!(
                report.manifest.entries[0].sha256,
                salt_types::sha256_hex(b"fixed cross-version sample\n")
            );
        }
    }

    fn raw_zip(names: &[&str], symlink: bool) -> Vec<u8> {
        let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
        let mut entries = Vec::new();
        let opts = SimpleFileOptions::default();
        for name in names {
            if symlink {
                zip.add_symlink(*name, "target", opts).unwrap();
            } else {
                zip.start_file(*name, opts).unwrap();
                zip.write_all(b"target").unwrap();
            }
            entries.push(BackupEntryMeta {
                path: (*name).into(),
                size_bytes: 6,
                sha256: salt_types::sha256_hex(b"target"),
                required: true,
            });
        }
        let manifest = BackupManifest {
            entries,
            ..Default::default()
        };
        zip.start_file("manifest.json", opts).unwrap();
        zip.write_all(&serde_json::to_vec(&manifest).unwrap())
            .unwrap();
        zip.finish().unwrap().into_inner()
    }

    #[test]
    fn rejects_unsafe_paths_and_links() {
        for name in ["../bad", "/bad", "C:/bad", "a\\bad", "a/../bad"] {
            assert!(
                verify(&raw_zip(&[name], false), None, BackupLimits::default()).is_err(),
                "{name}"
            );
        }
        assert!(verify(&raw_zip(&["link"], true), None, BackupLimits::default()).is_err());
    }

    #[test]
    fn rejects_case_collision_and_duplicate_paths() {
        let bytes = raw_zip(&["Abc", "abc"], false);
        assert!(verify(&bytes, None, BackupLimits::default()).is_err());
        // Replacing equal-length path names in the local and central headers creates a duplicate.
        let original = raw_zip(&["one", "two"], false);
        let mut duplicate = original.clone();
        for i in 0..original.len() - 3 {
            if &original[i..i + 3] == b"two" {
                duplicate[i..i + 3].copy_from_slice(b"one");
            }
        }
        assert!(verify(&duplicate, None, BackupLimits::default()).is_err());
    }

    #[test]
    fn rejects_unknown_components_and_limits() {
        let mut writer = BackupArchiveWriter::new(
            Vec::new(),
            None,
            true,
            BackupLimits::default(),
            Arc::new(AtomicBool::new(false)),
        )
        .unwrap();
        writer
            .add_bytes("root/snapshot.loro", &[0; 2048], true)
            .unwrap();
        let bytes = writer
            .finish(BackupManifest {
                required_components: vec!["future".into()],
                ..Default::default()
            })
            .unwrap()
            .0;
        assert!(matches!(
            verify(&bytes, None, BackupLimits::default()),
            Err(SaltError::UnsupportedFormat(_))
        ));
        let bytes = sample(None, &[0; 2048]);
        for limits in [
            BackupLimits {
                max_entry_bytes: 1024,
                ..Default::default()
            },
            BackupLimits {
                max_total_bytes: 2048,
                ..Default::default()
            },
            BackupLimits {
                max_entries: 1,
                ..Default::default()
            },
        ] {
            assert!(verify(&bytes, None, limits).is_err());
        }
    }

    #[test]
    fn cancellation_and_cleanup() {
        let parent = temp();
        let temp = BackupTempDir::new(parent.path(), "stale-").unwrap();
        let path = temp.path().to_owned();
        assert!(path.exists());
        drop(temp);
        assert!(!path.exists());
        let path = BackupTempDir::new(parent.path(), "stale-")
            .unwrap()
            .persist();
        cleanup_stale_temps(parent.path(), "stale-").unwrap();
        assert!(!path.exists());
        let flag = Arc::new(AtomicBool::new(false));
        let mut writer = BackupArchiveWriter::new(
            Vec::new(),
            None,
            true,
            BackupLimits::default(),
            flag.clone(),
        )
        .unwrap();
        flag.store(true, Ordering::Release);
        assert!(matches!(
            writer.add_bytes("data", b"cancel", true),
            Err(SaltError::Cancelled)
        ));
        let path = parent.path().join("archive");
        fs::write(&path, sample(None, b"test")).unwrap();
        assert!(matches!(
            verify_backup_archive(path, None, BackupLimits::default(), &flag),
            Err(SaltError::Cancelled)
        ));
    }
}
