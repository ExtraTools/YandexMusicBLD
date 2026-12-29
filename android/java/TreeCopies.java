package app.local.yandexmusicbld;

import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import static android.provider.DocumentsContract.Document.*;
import java.io.*;
import static app.local.yandexmusicbld.Core.*;

/** Android 8–9. Write only underneath the folder selected by the user.
 * Existing documents are never overwritten and file names are not paths. */
final class TreeCopies {
    private static final String KEY="publicAudioTree";
    private static final int ACCESS=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    static void enable(Intent result){
        Uri tree=result.getData();
        if(tree==null||!"content".equals(tree.getScheme())||!DocumentsContract.isTreeUri(tree)||
            (result.getFlags()&ACCESS)!=ACCESS)throw new SecurityException();
        app.getContentResolver().takePersistableUriPermission(tree,ACCESS);
        String previous=get(KEY);
        put(KEY,tree.toString());put("saveCopies","1");
        if(!previous.equals(tree.toString()))release(previous);
    }
    private static void release(String value){
        if(!value.isEmpty())try{
            // A read grant may also be used by the local music importer.
            app.getContentResolver().releasePersistableUriPermission(Uri.parse(value),Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        }catch(RuntimeException ignored){}
    }
    static void disable(){
        put("saveCopies","0");
        String old=get(KEY);prefs.edit().remove(KEY).apply();release(old);
    }
    private static Uri folder(ContentResolver resolver,Uri tree,Uri parent,String name)throws IOException{
        if(!name.matches("[a-zA-Z0-9_-]{1,68}"))throw new IOException();
        Uri list=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(parent));
        try(Cursor c=resolver.query(list,new String[]{COLUMN_DOCUMENT_ID,COLUMN_DISPLAY_NAME,COLUMN_MIME_TYPE},null,null,null)){
            if(c==null)throw new IOException();
            while(c.moveToNext()){
                if(!name.equals(c.getString(1)))continue;
                if(!MIME_TYPE_DIR.equals(c.getString(2)))throw new IOException();
                return DocumentsContract.buildDocumentUriUsingTree(tree,c.getString(0));
            }
        }
        Uri child=DocumentsContract.createDocument(resolver,parent,MIME_TYPE_DIR,name);
        if(child==null)throw new IOException();
        return child;
    }
    static Uri write(File file,String owner,String location,String mime,String name)throws IOException{
        ContentResolver resolver=app.getContentResolver();
        String key=get(KEY);
        if(key.isEmpty())throw new IOException();
        Uri tree=Uri.parse(key);
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        for(String sub:("YandexMusicBLD/"+location).split("/")){
            if(!key.equals(get(KEY))||!on("saveCopies")||!Net.uid().equals(owner))throw new InterruptedIOException();
            parent=folder(resolver,tree,parent,sub);
        }
        Uri created=DocumentsContract.createDocument(resolver,parent,mime,name);
        if(created==null)throw new IOException();
        try{
            PublicAudio.copy(file,created,owner,true);
            if(!key.equals(get(KEY))||!on("saveCopies")||!Net.uid().equals(owner))throw new InterruptedIOException();
            return created;
        }catch(IOException|RuntimeException failure){
            try{DocumentsContract.deleteDocument(resolver,created);}catch(Exception ignored){}
            throw failure;
        }
    }
}
