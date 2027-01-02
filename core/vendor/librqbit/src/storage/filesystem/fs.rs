//! KiteTorrent patch: file handles are opened on demand and bounded, so torrents
//! with many files cannot exhaust the process descriptor limit.

use std::{
    collections::HashMap,
    fs::{File, OpenOptions},
    io::IoSlice,
    path::{Path, PathBuf},
    sync::Arc,
};

use anyhow::Context;
use parking_lot::Mutex;
use tracing::warn;

use crate::{
    storage::{StorageFactoryExt, filesystem::opened_file::OurFileExt},
    torrent_state::{ManagedTorrentShared, TorrentMetadata},
};

use crate::storage::{StorageFactory, TorrentStorage};

const MAX_OPEN_FILES: usize = 64;

#[derive(Default, Clone, Copy)]
pub struct FilesystemStorageFactory {}

impl StorageFactory for FilesystemStorageFactory {
    type Storage = FilesystemStorage;

    fn create(
        &self,
        shared: &ManagedTorrentShared,
        _metadata: &TorrentMetadata,
    ) -> anyhow::Result<FilesystemStorage> {
        Ok(FilesystemStorage {
            output_folder: shared.options.output_folder.clone(),
            files: Default::default(),
        })
    }

    fn clone_box(&self) -> crate::storage::BoxStorageFactory {
        self.boxed()
    }
}

#[derive(Default)]
struct Files {
    paths: Vec<Option<PathBuf>>,
    open: HashMap<usize, Arc<File>>,
}

pub struct FilesystemStorage {
    pub(crate) output_folder: PathBuf,
    files: Mutex<Files>,
}

impl FilesystemStorage {
    fn file(&self, file_id: usize) -> anyhow::Result<Arc<File>> {
        let mut g = self.files.lock();
        if let Some(f) = g.open.get(&file_id) {
            return Ok(f.clone());
        }
        let path = g
            .paths
            .get(file_id)
            .and_then(|p| p.as_ref())
            .ok_or(crate::Error::FsFileIsNone)?;
        let f = Arc::new(
            OpenOptions::new()
                .read(true)
                .write(true)
                .open(path)
                .with_context(|| format!("error opening {path:?}"))?,
        );
        if g.open.len() >= MAX_OPEN_FILES
            && let Some(evict) = g.open.keys().next().copied()
        {
            g.open.remove(&evict);
        }
        g.open.insert(file_id, f.clone());
        Ok(f)
    }
}

impl TorrentStorage for FilesystemStorage {
    fn pread_exact(&self, file_id: usize, offset: u64, buf: &mut [u8]) -> anyhow::Result<()> {
        self.file(file_id)?.pread_exact(offset, buf)
    }

    fn pwrite_all(&self, file_id: usize, offset: u64, buf: &[u8]) -> anyhow::Result<()> {
        self.file(file_id)?.pwrite_all(offset, buf)
    }

    fn pwrite_all_vectored(
        &self,
        file_id: usize,
        offset: u64,
        bufs: [IoSlice<'_>; 2],
    ) -> anyhow::Result<usize> {
        self.file(file_id)?.pwrite_all_vectored(offset, bufs)
    }

    fn remove_file(&self, file_id: usize, filename: &Path) -> anyhow::Result<()> {
        self.files.lock().open.remove(&file_id);
        Ok(std::fs::remove_file(self.output_folder.join(filename))?)
    }

    fn ensure_file_length(&self, file_id: usize, len: u64) -> anyhow::Result<()> {
        Ok(self.file(file_id)?.set_len(len)?)
    }

    fn take(&self) -> anyhow::Result<Box<dyn TorrentStorage>> {
        Ok(Box::new(Self {
            files: Mutex::new(std::mem::take(&mut *self.files.lock())),
            output_folder: self.output_folder.clone(),
        }))
    }

    fn remove_directory_if_empty(&self, path: &Path) -> anyhow::Result<()> {
        let path = self.output_folder.join(path);
        if !path.is_dir() {
            anyhow::bail!("cannot remove dir: {path:?} is not a directory")
        }
        if std::fs::read_dir(&path)?.count() == 0 {
            std::fs::remove_dir(&path).with_context(|| format!("error removing {path:?}"))
        } else {
            warn!("did not remove {path:?} as it was not empty");
            Ok(())
        }
    }

    fn init(
        &mut self,
        shared: &ManagedTorrentShared,
        metadata: &TorrentMetadata,
    ) -> anyhow::Result<()> {
        let mut files = Files::default();
        for (idx, file_details) in metadata.file_infos.iter().enumerate() {
            if file_details.attrs.padding {
                files.paths.push(None);
                continue;
            };
            let full_path = self.output_folder.join(&file_details.relative_filename);
            std::fs::create_dir_all(full_path.parent().context("bug: no parent")?)
                .with_context(|| format!("error creating folder for {full_path:?}"))?;
            let f = OpenOptions::new()
                .create(shared.options.allow_overwrite)
                .create_new(!shared.options.allow_overwrite)
                .truncate(false)
                .read(true)
                .write(true)
                .open(&full_path)
                .with_context(|| format!("error creating file {full_path:?}"))?;
            if files.open.len() < MAX_OPEN_FILES {
                files.open.insert(idx, Arc::new(f));
            }
            files.paths.push(Some(full_path));
        }

        *self.files.get_mut() = files;
        Ok(())
    }
}
