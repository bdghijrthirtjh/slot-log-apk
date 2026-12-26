package jp.example.slotlog;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import androidx.activity.result.ActivityResult;
import androidx.documentfile.provider.DocumentFile;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Set;

@CapacitorPlugin(name = "SdOrganizer")
public class SdOrganizerPlugin extends Plugin {
    private String pendingCallId = null;

    @PluginMethod
    public void pickFolder(PluginCall call) {
        pendingCallId = call.getCallbackId();
        bridge.saveCall(call);
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION |
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION |
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION |
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        );
        startActivityForResult(call, intent, "onFolderPicked");
    }

    @ActivityCallback
    private void onFolderPicked(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
            call.reject("フォルダ選択がキャンセルされました");
            return;
        }
        Uri treeUri = result.getData().getData();
        if (treeUri == null) {
            call.reject("URIを取得できませんでした");
            return;
        }
        int takeFlags = result.getData().getFlags()
            & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            getContext().getContentResolver().takePersistableUriPermission(treeUri, takeFlags);
        } catch (Exception ignored) {}

        JSObject ret = new JSObject();
        ret.put("treeUri", treeUri.toString());
        call.resolve(ret);
    }

    @PluginMethod
    public void scanRecursive(PluginCall call) {
        String treeUriStr = call.getString("treeUri");
        if (treeUriStr == null) {
            call.reject("treeUriが必要です");
            return;
        }
        DocumentFile root = DocumentFile.fromTreeUri(getContext(), Uri.parse(treeUriStr));
        if (root == null || !root.exists()) {
            call.reject("フォルダにアクセスできません");
            return;
        }
        JSArray files = new JSArray();
        collectFilesRecursive(root, "", files);
        JSObject ret = new JSObject();
        ret.put("files", files);
        call.resolve(ret);
    }

    private void collectFilesRecursive(DocumentFile dir, String relPath, JSArray out) {
        DocumentFile[] children = dir.listFiles();
        if (children == null) return;
        for (DocumentFile f : children) {
            String name = f.getName() != null ? f.getName() : "";
            String nextRel = relPath.isEmpty() ? name : (relPath + "/" + name);
            if (f.isDirectory()) {
                // 日付フォルダ（YYYY-MM-DD）の二重ネストを避けたい場合はここで除外可能
                collectFilesRecursive(f, nextRel, out);
            } else if (f.isFile() && isImage(name)) {
                JSObject item = new JSObject();
                item.put("uri", f.getUri().toString());
                item.put("name", name);
                item.put("relPath", nextRel);
                item.put("size", f.length());
                item.put("lastModified", f.lastModified());
                out.put(item);
            }
        }
    }

    private boolean isImage(String name) {
        String lower = name.toLowerCase();
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
               lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".heic");
    }

    @PluginMethod
    public void organizeByDate(PluginCall call) {
        String treeUriStr = call.getString("treeUri");
        JSArray items = call.getArray("items");
        boolean moveFiles = call.getBoolean("move", false);
        if (treeUriStr == null || items == null) {
            call.reject("パラメータが不足しています");
            return;
        }
        DocumentFile root = DocumentFile.fromTreeUri(getContext(), Uri.parse(treeUriStr));
        if (root == null || !root.canWrite()) {
            call.reject("SDフォルダへの書き込み権限がありません");
            return;
        }

        int organized = 0;
        int skipped = 0;
        Set<String> createdDirs = new HashSet<>();

        try {
            for (int i = 0; i < items.length(); i++) {
                org.json.JSONObject obj = items.getJSONObject(i);
                String srcUriStr = obj.getString("uri");
                String dateFolder = obj.getString("date");
                String fileName = obj.getString("name");

                DocumentFile targetDir = findOrCreateDir(root, dateFolder);
                if (targetDir == null) continue;

                DocumentFile existing = targetDir.findFile(fileName);
                if (existing != null && existing.exists()) {
                    skipped++;
                    continue;
                }

                DocumentFile dest = targetDir.createFile("image/*", fileName);
                if (dest == null) continue;

                Uri srcUri = Uri.parse(srcUriStr);
                try (InputStream in = getContext().getContentResolver().openInputStream(srcUri);
                     OutputStream out = getContext().getContentResolver().openOutputStream(dest.getUri())) {
                    if (in == null || out == null) continue;
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                    out.flush();
                }

                if (moveFiles) {
                    DocumentFile srcDoc = DocumentFile.fromSingleUri(getContext(), srcUri);
                    if (srcDoc != null) srcDoc.delete();
                }
                organized++;
            }
            JSObject ret = new JSObject();
            ret.put("organized", organized);
            ret.put("skipped", skipped);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("整理中にエラー: " + e.getMessage());
        }
    }

    private DocumentFile findOrCreateDir(DocumentFile root, String name) {
        DocumentFile found = root.findFile(name);
        if (found != null && found.isDirectory()) return found;
        return root.createDirectory(name);
    }
}
