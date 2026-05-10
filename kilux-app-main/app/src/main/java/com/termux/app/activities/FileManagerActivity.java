package com.termux.app.activities;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SearchView;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;
import com.termux.app.filemanager.FileItem;
import com.termux.app.filemanager.FileListAdapter;
import com.termux.app.filemanager.FileOperationHelper;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Stack;

public class FileManagerActivity extends AppCompatActivity {

    private RecyclerView fileList;
    private LinearLayout breadcrumbContainer;
    private FileListAdapter adapter;
    private File currentDir;
    private final Stack<File> backStack = new Stack<>();
    private List<File> clipBoard;
    private boolean clipBoardIsCut;
    private SearchView searchView;
    private String searchQuery = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_file_manager);

        Toolbar toolbar = findViewById(com.termux.shared.R.id.toolbar);
        if (toolbar != null) {
            setSupportActionBar(toolbar);
            toolbar.setNavigationOnClickListener(v -> onBackPressed());
            ActionBar actionBar = getSupportActionBar();
            if (actionBar != null) {
                actionBar.setDisplayHomeAsUpEnabled(true);
            }
        }

        breadcrumbContainer = findViewById(R.id.breadcrumb_container);

        fileList = findViewById(R.id.file_list);
        fileList.setLayoutManager(new LinearLayoutManager(this));

        adapter = new FileListAdapter(this);
        adapter.setOnItemClickListener(this::onItemClick);
        adapter.setOnItemLongClickListener(this::onItemLongClick);
        fileList.setAdapter(adapter);

        File root = TermuxConstants.TERMUX_FILES_DIR;
        if (!root.exists() || !root.isDirectory()) {
            Toast.makeText(this, "Files directory not accessible", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        navigateTo(root);
    }

    private void navigateTo(File dir) {
        if (currentDir != null && !currentDir.equals(dir)) {
            backStack.push(currentDir);
        }
        currentDir = dir;
        setTitle(dir.getPath());
        updateBreadcrumb();
        loadDirectory();
    }

    private void navigateUp() {
        if (!backStack.isEmpty()) {
            currentDir = backStack.pop();
            setTitle(currentDir.getPath());
            updateBreadcrumb();
            loadDirectory();
        } else {
            finish();
        }
    }

    private void loadDirectory() {
        File[] files = currentDir.listFiles();
        List<FileItem> items = new ArrayList<>();

        if (files != null) {
            for (File f : files) {
                FileItem item = new FileItem(f);
                if (searchQuery.isEmpty()
                        || item.name.toLowerCase().contains(searchQuery.toLowerCase())) {
                    items.add(item);
                }
            }
        }

        adapter.setItems(items);
    }

    private void updateBreadcrumb() {
        breadcrumbContainer.removeAllViews();

        List<File> path = new ArrayList<>();
        File f = currentDir;
        while (f != null) {
            path.add(f);
            f = f.getParentFile();
        }
        Collections.reverse(path);

        for (int i = 0; i < path.size(); i++) {
            final File dir = path.get(i);
            boolean isLast = (i == path.size() - 1);

            if (i > 0) {
                TextView sep = new TextView(this);
                sep.setText(" / ");
                sep.setTextColor(getResources().getColor(
                        android.R.attr.textColorSecondary, getTheme()));
                sep.setTextSize(12);
                breadcrumbContainer.addView(sep);
            }

            TextView seg = new TextView(this);
            seg.setText(dir.getName().isEmpty() ? "/" : dir.getName());
            seg.setTextSize(12);
            if (isLast) {
                seg.setTextColor(getResources().getColor(
                        android.R.attr.textColorPrimary, getTheme()));
            } else {
                seg.setTextColor(getResources().getColor(
                        android.R.attr.textColorSecondary, getTheme()));
                seg.setOnClickListener(v -> {
                    while (!backStack.isEmpty()
                            && !isParentOf(dir, backStack.peek())) {
                        backStack.pop();
                    }
                    navigateTo(dir);
                });
            }
            breadcrumbContainer.addView(seg);
        }
    }

    private boolean isParentOf(File potentialParent, File child) {
        File p = child.getParentFile();
        while (p != null) {
            if (p.equals(potentialParent)) return true;
            p = p.getParentFile();
        }
        return false;
    }

    private void onItemClick(FileItem item, int position) {
        if (item.isDirectory) {
            navigateTo(item.file);
        } else {
            openFile(item.file);
        }
    }

    private void onItemLongClick(FileItem item, int position) {
        invalidateOptionsMenu();
        showContextMenu(item);
    }

    private void openFile(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, getMimeType(file.getName()));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open file", Toast.LENGTH_SHORT).show();
        }
    }

    private String getMimeType(String filename) {
        String ext = filename.contains(".") ?
                filename.substring(filename.lastIndexOf(".")).toLowerCase() : "";
        switch (ext) {
            case ".txt": case ".md": case ".sh": case ".py": case ".js": case ".java":
            case ".xml": case ".json": case ".yml": case ".yaml": case ".properties":
                return "text/plain";
            case ".html": case ".htm": return "text/html";
            case ".pdf": return "application/pdf";
            case ".png": return "image/png";
            case ".jpg": case ".jpeg": return "image/jpeg";
            case ".gif": return "image/gif";
            case ".mp4": return "video/mp4";
            case ".mp3": return "audio/mpeg";
            case ".zip": return "application/zip";
            case ".apk": return "application/vnd.android.package-archive";
            default: return "*/*";
        }
    }

    // Menu

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.file_manager_menu, menu);

        MenuItem searchItem = menu.findItem(R.id.menu_search);
        searchView = (SearchView) searchItem.getActionView();
        searchView.setQueryHint(getString(R.string.action_search));
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                searchQuery = query;
                loadDirectory();
                return true;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                searchQuery = newText;
                loadDirectory();
                return true;
            }
        });

        MenuItem selectAllItem = menu.findItem(R.id.menu_select_all);
        selectAllItem.setVisible(adapter.isSelectionMode());

        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem selectAllItem = menu.findItem(R.id.menu_select_all);
        if (selectAllItem != null) {
            selectAllItem.setVisible(adapter.isSelectionMode());
        }

        MenuItem newFolderItem = menu.findItem(R.id.menu_new_folder);
        if (newFolderItem != null) {
            newFolderItem.setVisible(!adapter.isSelectionMode());
        }

        MenuItem searchItem = menu.findItem(R.id.menu_search);
        if (searchItem != null) {
            searchItem.setVisible(!adapter.isSelectionMode());
        }

        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();

        if (id == R.id.menu_new_folder) {
            showNewFolderDialog();
            return true;
        } else if (id == R.id.menu_select_all) {
            adapter.selectAll();
            return true;
        } else if (id == android.R.id.home) {
            onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // Dialogs

    private void showNewFolderDialog() {
        EditText input = new EditText(this);
        input.setHint(R.string.folder_name_hint);
        new AlertDialog.Builder(this)
                .setTitle(R.string.action_new_folder)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        File folder = FileOperationHelper.createFolder(currentDir, name);
                        if (folder != null) {
                            Toast.makeText(this, R.string.toast_folder_created,
                                    Toast.LENGTH_SHORT).show();
                            loadDirectory();
                        } else {
                            Toast.makeText(this, "Failed to create folder",
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showRenameDialog(FileItem item) {
        EditText input = new EditText(this);
        input.setText(item.name);
        input.setHint(R.string.rename_hint);
        input.setSelection(item.name.length());
        new AlertDialog.Builder(this)
                .setTitle(R.string.action_rename)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String newName = input.getText().toString().trim();
                    if (!newName.isEmpty() && !newName.equals(item.name)) {
                        File dest = new File(item.file.getParent(), newName);
                        if (dest.exists()) {
                            new AlertDialog.Builder(this)
                                    .setTitle("File exists")
                                    .setMessage("Overwrite?")
                                    .setPositiveButton(android.R.string.ok, (d2, w2) -> {
                                        FileOperationHelper.deleteRecursive(dest);
                                        if (FileOperationHelper.rename(item.file, newName)) {
                                            Toast.makeText(this, R.string.toast_renamed,
                                                    Toast.LENGTH_SHORT).show();
                                            loadDirectory();
                                        }
                                    })
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .show();
                        } else {
                            if (FileOperationHelper.rename(item.file, newName)) {
                                Toast.makeText(this, R.string.toast_renamed,
                                        Toast.LENGTH_SHORT).show();
                                loadDirectory();
                            }
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showDeleteDialog(List<FileItem> items) {
        String message;
        if (items.size() == 1) {
            message = getString(R.string.confirm_delete_message, items.get(0).name);
        } else {
            message = getString(R.string.confirm_delete_multiple, items.size());
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.confirm_delete_title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    for (FileItem item : items) {
                        FileOperationHelper.deleteRecursive(item.file);
                    }
                    Toast.makeText(this, R.string.toast_deleted,
                            Toast.LENGTH_SHORT).show();
                    adapter.clearSelection();
                    loadDirectory();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showContextMenu(FileItem item) {
        String[] options = {"Open", "Rename", "Delete", "Copy", "Cut"};
        new AlertDialog.Builder(this)
                .setTitle(item.name)
                .setItems(options, (d, which) -> {
                    switch (which) {
                        case 0:
                            onItemClick(item, -1);
                            if (adapter.isSelectionMode()) {
                                adapter.clearSelection();
                                invalidateOptionsMenu();
                            }
                            break;
                        case 1:
                            adapter.clearSelection();
                            invalidateOptionsMenu();
                            showRenameDialog(item);
                            break;
                        case 2:
                            showDeleteDialog(Arrays.asList(item));
                            break;
                        case 3:
                            clipBoard = new ArrayList<>();
                            clipBoard.add(item.file);
                            clipBoardIsCut = false;
                            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
                            adapter.clearSelection();
                            invalidateOptionsMenu();
                            break;
                        case 4:
                            clipBoard = new ArrayList<>();
                            clipBoard.add(item.file);
                            clipBoardIsCut = true;
                            Toast.makeText(this, "Cut", Toast.LENGTH_SHORT).show();
                            adapter.clearSelection();
                            invalidateOptionsMenu();
                            break;
                    }
                })
                .show();
    }

    // Back Navigation

    @Override
    public void onBackPressed() {
        if (adapter.isSelectionMode()) {
            adapter.clearSelection();
            invalidateOptionsMenu();
        } else if (!backStack.isEmpty()) {
            navigateUp();
        } else {
            super.onBackPressed();
        }
    }
}
