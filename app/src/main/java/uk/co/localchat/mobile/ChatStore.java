package uk.co.localchat.mobile;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** Durable private SQLite state; legacy WebView storage is migrated by the UI. */
final class ChatStore extends SQLiteOpenHelper {
    ChatStore(Context context){super(context,"localchat-state.db",null,1);}
    @Override public void onCreate(SQLiteDatabase db){db.execSQL("CREATE TABLE state (name TEXT PRIMARY KEY, value TEXT NOT NULL)");}
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){}
    synchronized String load(String name){
        try(Cursor c=getReadableDatabase().query("state",new String[]{"value"},"name=?",new String[]{name},null,null,null)){
            return c.moveToFirst()?c.getString(0):"";
        }catch(Exception e){return "";}
    }
    synchronized boolean save(String name,String value){
        if(value==null||value.length()>8_000_000)return false;
        try{
            ContentValues data=new ContentValues();data.put("name",name);data.put("value",value);
            return getWritableDatabase().insertWithOnConflict("state",null,data,SQLiteDatabase.CONFLICT_REPLACE)!=-1;
        }catch(Exception e){return false;}
    }
}
