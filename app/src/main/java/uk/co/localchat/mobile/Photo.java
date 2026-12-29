package uk.co.localchat.mobile;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.UUID;

final class Photo {
    final String key=UUID.randomUUID().toString();
    final String jpeg, detailJpeg, preview, text;
    Photo(Bitmap bitmap) {
        String words="";
        try (var reader=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)) {
            words=Tasks.await(reader.process(InputImage.fromBitmap(bitmap,0))).getText().trim();
        } catch(Exception ignored) { /* Route to vision if the local recognizer fails. */ }
        text=words.substring(0,Math.min(2400,words.length()));
        jpeg=encode(bitmap,640);
        detailJpeg=Math.max(bitmap.getWidth(),bitmap.getHeight())>640?encode(bitmap,960):jpeg;
        preview=encode(bitmap,120);
        bitmap.recycle();
    }
    private static String encode(Bitmap b,int max) {
        double ratio=Math.min(1.0,(double)max/Math.max(b.getWidth(),b.getHeight()));
        Bitmap small=Bitmap.createScaledBitmap(b,Math.max(1,(int)(b.getWidth()*ratio)),Math.max(1,(int)(b.getHeight()*ratio)),true);
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        small.compress(Bitmap.CompressFormat.JPEG,86,out);
        if(small!=b)small.recycle();
        return Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP);
    }
    static Photo load(ContentResolver resolver,Uri uri)throws Exception{
        if(!"content".equals(uri.getScheme()))throw new java.io.IOException();
        BitmapFactory.Options o=new BitmapFactory.Options();
        o.inJustDecodeBounds=true;
        try(InputStream in=resolver.openInputStream(uri)){BitmapFactory.decodeStream(in,null,o);}
        int w=o.outWidth,h=o.outHeight;
        if(w<=0||h<=0||Math.max(w,h)>32768)throw new java.io.IOException();
        o.inJustDecodeBounds=false;
        o.inSampleSize=1;
        while(Math.max(w,h)/o.inSampleSize>2048)o.inSampleSize*=2;
        try(InputStream in=resolver.openInputStream(uri)){
            Bitmap bitmap=BitmapFactory.decodeStream(in,null,o);
            if(bitmap==null)throw new java.io.IOException();
            return new Photo(bitmap);
        }
    }
}
