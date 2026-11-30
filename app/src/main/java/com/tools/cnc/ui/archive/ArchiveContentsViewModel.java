package com.tools.cnc.ui.archive;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.tools.cnc.core.archive.ArchiveContents;
import com.tools.cnc.core.archive.ArchiveManager;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Reads the entry list of one archive.
 *
 * <p>Kept in a ViewModel so a rotation neither re-reads the archive nor loses a
 * list the user already unlocked with a password.</p>
 */
public class ArchiveContentsViewModel extends ViewModel {

    private final MutableLiveData<ArchiveContents> contents = new MutableLiveData<>();
    private final MutableLiveData<Boolean> loading = new MutableLiveData<>(false);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    public LiveData<ArchiveContents> getContents() {
        return contents;
    }

    public LiveData<Boolean> isLoading() {
        return loading;
    }

    /** Re-reads the archive; calling again with a password unlocks encrypted headers. */
    public void load(File archive, String password) {
        if (archive == null) {
            return;
        }
        loading.setValue(true);
        worker.execute(() -> {
            ArchiveContents result = new ArchiveManager().listContents(archive, password);
            loading.postValue(false);
            contents.postValue(result);
        });
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        worker.shutdownNow();
    }
}
