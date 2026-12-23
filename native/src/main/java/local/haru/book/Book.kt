package local.haru.book

import android.content.Context
import android.database.sqlite.*
import android.graphics.*
import android.net.Uri
import android.security.keystore.*
import android.util.Base64
import org.json.*
import java.security.*
import java.time.*
import java.util.UUID
import javax.crypto.*
import javax.crypto.spec.*
import java.io.ByteArrayOutputStream

fun uid() = UUID.randomUUID().toString()
fun ByteArray.b64(): String = Base64.encodeToString(this, Base64.NO_WRAP)
fun String.bytes(): ByteArray = Base64.decode(this, Base64.DEFAULT)
fun salt() = ByteArray(16).also { SecureRandom().nextBytes(it) }.b64()
fun derive(pin:String,s:String) = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
    .generateSecret(PBEKeySpec(pin.toCharArray(),s.bytes(),600000,256)).encoded,"AES")
fun seal(raw:ByteArray,k:SecretKey):ByteArray {
    val c=Cipher.getInstance("AES/GCM/NoPadding")
    c.init(Cipher.ENCRYPT_MODE,k)
    return c.iv+c.doFinal(raw)
}
fun open(raw:ByteArray,k:SecretKey):ByteArray {
    val c=Cipher.getInstance("AES/GCM/NoPadding")
    c.init(Cipher.DECRYPT_MODE,k,GCMParameterSpec(128,raw,0,12))
    return c.doFinal(raw,12,raw.size-12)
}

data class Part(val text:String="",val pic:String="",val id:String=uid(),val width:Int=100)
data class Memo(val quote:String,val content:String,val offset:Int,val block:String,val id:String=uid())
data class Note @JvmOverloads constructor(val id:String=uid(), val day:LocalDate=LocalDate.now(),
    val time:String=LocalTime.now().toString().take(5),val title:String="",
    val parts:List<Part> = listOf(Part()),val deleted:Long=0,val links:List<String> = emptyList(),
    val until:Long=0,val memos:List<Memo> = emptyList()) {
    fun sealedNow()=until>LocalDate.now().toEpochDay()

    val body get()=parts.joinToString("\n"){it.text}
    val heading get()=title.ifBlank {body.trim().lineSequence().first().ifBlank {"사진 기록"}}
    val count get()=parts.sumOf { it.text.codePointCount(0,it.text.length) }
    val tags get()=Regex("""(?:^|\s)#([\p{L}\p{N}_-]+)""").findAll("$title\n$body").map{it.groupValues[1]}.distinct().toList()
    fun json()=JSONObject().put("id",id).put("day",day.toString()).put("time",time)
        .put("until",until).put("memos",JSONArray().apply{memos.forEach{
            put(JSONObject().put("id",it.id).put("quote",it.quote).put("content",it.content).put("offset",it.offset).put("block",it.block))
        }}).put("title",title).put("deleted",deleted).put("links",JSONArray(links)).put("parts",JSONArray().apply{
            parts.forEach {put(JSONObject().put("text",it.text).put("pic",it.pic).put("id",it.id).put("width",it.width))}
        })
}
fun readNote(o:JSONObject):Note {
    val a=o.getJSONArray("parts")
    val p=List(a.length()){i->a.getJSONObject(i).let{Part(it.getString("text"),it.getString("pic"),it.getString("id"),it.optInt("width",100).coerceIn(25,100))}}
    require(p.isNotEmpty() && p.last().pic.isEmpty() && p.distinctBy{it.id}.size==p.size)
    return Note(o.getString("id"),LocalDate.parse(o.getString("day")),o.getString("time"),
        o.getString("title"),p,o.optLong("deleted"),o.optJSONArray("links")?.let{arr->
            List(arr.length()){arr.getString(it)}.distinct()
        }.orEmpty(),o.optLong("until"),o.optJSONArray("memos")?.let{a->
            List(a.length()){a.getJSONObject(it).run{Memo(getString("quote"),getString("content"),getInt("offset"),getString("block"),getString("id"))}}
        }.orEmpty())
}

class Book(val ctx:Context):SQLiteOpenHelper(ctx,"haru_native.db",null,1) {
    private val key by lazy {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        ks.getKey("diary2",null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder("diary2",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        }.generateKey()
    }
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE notes(id TEXT PRIMARY KEY, data BLOB)")
        db.execSQL("CREATE TABLE revisions(id TEXT, stamp INTEGER, data BLOB)")
        db.execSQL("CREATE TABLE photos(id TEXT PRIMARY KEY, data BLOB)")
    }
    override fun onUpgrade(db:SQLiteDatabase,a:Int,b:Int) {}
    private val db get()=writableDatabase
    private fun transaction(f:()->Unit){
        db.beginTransaction()
        try { f();db.setTransactionSuccessful() } finally {db.endTransaction()}
    }
    fun usage()=listOf("notes","photos","revisions").map{table->
        db.rawQuery("SELECT coalesce(sum(length(data)),0) FROM $table",null).use{it.moveToFirst();it.getLong(0)}
    }
    private fun decode(b:ByteArray)=readNote(JSONObject(String(open(b,key),Charsets.UTF_8)))
    fun all()=db.rawQuery("SELECT data FROM notes",null).use {c->
        buildList {while(c.moveToNext())add(decode(c.getBlob(0)))}
    }
    fun history(id:String)=db.rawQuery("SELECT stamp,data FROM revisions WHERE id=? ORDER BY rowid DESC",arrayOf(id)).use{c->
        buildList {while(c.moveToNext())add(c.getLong(0) to decode(c.getBlob(1)))}
    }
    fun save(n:Note,before:Note?=null){transaction {
        if(before!=null) db.execSQL("INSERT INTO revisions VALUES(?,?,?)",arrayOf(n.id,System.currentTimeMillis(),seal(before.json().toString().toByteArray(),key)))
        db.execSQL("INSERT OR REPLACE INTO notes VALUES(?,?)",arrayOf(n.id,seal(n.json().toString().toByteArray(),key)))
    }
        if(!db.inTransaction())backupChanged(ctx,listOf(n.id))
    }
    fun purge(ids:List<String>){transaction {
        ids.forEach {id-> for(t in listOf("notes","revisions")) db.delete(t,"id=?",arrayOf(id)) }
        val keep=mutableSetOf<String>()
        for(t in listOf("notes","revisions")) db.rawQuery("SELECT data FROM $t",null).use{c->
            while(c.moveToNext())decode(c.getBlob(0)).parts.forEach{keep.add(it.pic)}
        }
        val unused=db.rawQuery("SELECT id FROM photos",null).use{c->buildList<String>{
            while(c.moveToNext())if(c.getString(0) !in keep)add(c.getString(0))
        }}
        unused.forEach{db.delete("photos","id=?",arrayOf(it))}
    }
        backupChanged(ctx,ids)
    }
    private fun putPhoto(id:String,b:ByteArray){
        require(b.size<1500000)
        db.execSQL("INSERT INTO photos VALUES(?,?)",arrayOf(id,seal(b,key)))
    }
    internal fun photo(id:String)=db.rawQuery("SELECT data FROM photos WHERE id=?",arrayOf(id)).use{c->
        check(c.moveToFirst());open(c.getBlob(0),key)
    }
    fun thumbnail(id:String):Bitmap?=photo(id).let{BitmapFactory.decodeByteArray(it,0,it.size,BitmapFactory.Options().apply{inSampleSize=8})}
    fun bitmap(id:String):Bitmap?=photo(id).let{BitmapFactory.decodeByteArray(it,0,it.size)}
    fun addPhotos(uris:List<Uri>):List<Part> {
        val result=mutableListOf<Part>()
        transaction {
            uris.distinct().forEach{u->
                val bmp=ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver,u)){d,info,_->
                    val w=info.size.width;val h=info.size.height
                    val ratio=minOf(1.0,1600.0/maxOf(w,h))
                    d.setTargetSize(maxOf(1,(w*ratio).toInt()),maxOf(1,(h*ratio).toInt()))
                    d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                }
                val out=ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG,82,out);bmp.recycle()
                val id=uid();putPhoto(id,out.toByteArray());result.add(Part(pic=id))
            }
        }
        return result
    }
    fun export(uri:Uri,p:String) {
        val a=JSONArray();val pics=JSONObject();val rev=JSONArray()
        fun collect(n:Note){n.parts.filter{it.pic.isNotEmpty()&&!pics.has(it.pic)}.forEach{pics.put(it.pic,photo(it.pic).b64())}}
        all().forEach{n->a.put(n.json());collect(n)
            history(n.id).forEach{(stamp,old)->rev.put(JSONObject().put("stamp",stamp).put("note",old.json()));collect(old)}
        }
        val s=salt()
        val data=JSONObject().put("notes",a).put("photos",pics).put("history",rev).toString()
        val bytes=seal(data.toByteArray(),derive(p,s))
        val file=JSONObject().put("version",2).put("salt",s).put("cipher",bytes.b64())
        requireNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(file.toString())}
    }
    fun importFile(uri:Uri,p:String):Int {
        val f=JSONObject(requireNotNull(ctx.contentResolver.openInputStream(uri)).bufferedReader().use{it.readText()})
        val v=f.getInt("version");require(v in 1..2)
        val bytes=(if(v==1) f.getString("iv").bytes() else byteArrayOf())+f.getString("cipher").bytes()
        val raw=String(open(bytes,derive(p,f.getString("salt"))),Charsets.UTF_8)
        return restoreData(v,raw)
    }
    fun restoreData(v:Int,raw:String,photoSource:((String)->ByteArray)?=null):Int{
        var count=0
        transaction {
            val existing=all().associateBy{it.id}.toMutableMap()
            fun insert(n:Note):String? {
                if(n==existing[n.id])return null
                val copy=if(n.id in existing)n.copy(id=uid()) else n
                save(copy);existing[copy.id]=copy;count++;return copy.id
            }
            if(v==1){
                val arr=JSONArray(raw)
                repeat(arr.length()){i->
                    val o=arr.getJSONObject(i);val pic=o.optString("pic")
                    val parts=mutableListOf(Part(o.getString("body")))
                    if(pic.isNotEmpty()){
                        val id=uid();putPhoto(id,pic.substringAfter(",").bytes());parts.add(Part(pic=id));parts.add(Part())
                    }
                    insert(Note("web-"+o.getString("id"),LocalDate.parse(o.getString("day")),o.getString("time"),o.getString("title"),parts))
                }
            }else{
                val obj=JSONObject(raw);val photos=obj.getJSONObject("photos")
                val mapping=mutableMapOf<String,String>()
                fun mapped(n:Note)=n.copy(parts=n.parts.map{part->
                    if(part.pic.isBlank())part else part.copy(pic=mapping.getOrPut(part.pic){
                        val b=photoSource?.invoke(part.pic)?:photos.getString(part.pic).bytes()
                        val old=runCatching{photo(part.pic)}.getOrNull()
                        if(old!=null&&old.contentEquals(b))part.pic else (if(old==null)part.pic else uid()).also{putPhoto(it,b)}
                    })
                })
                val notes=obj.getJSONArray("notes");val ids=mutableMapOf<String,String>()
                val incoming=List(notes.length()){mapped(readNote(notes.getJSONObject(it)))}
                require(incoming.distinctBy{it.id}.size==incoming.size)
                incoming.filter{existing[it.id]!=it}.forEach{ids[it.id]=if(it.id in existing)uid() else it.id}
                // Copy unchanged parents as well if a linked target has a conflicting local version.
                var changed=true
                while(changed){
                    changed=false
                    for(n in incoming)if(n.id !in ids&&n.links.any{it in ids&&ids[it]!=it}){
                        ids[n.id]=uid();changed=true
                    }
                }
                fun remap(n:Note)=n.copy(id=ids[n.id]?:n.id,links=n.links.map{ids[it]?:it})
                incoming.filter{it.id in ids}.forEach{insert(remap(it))}
                val rev=obj.getJSONArray("history")
                for(i in rev.length()-1 downTo 0){
                    val r=rev.getJSONObject(i);val n=readNote(r.getJSONObject("note"))
                    ids[n.id]?.let{id->db.execSQL("INSERT INTO revisions VALUES(?,?,?)",arrayOf(id,r.getLong("stamp"),seal(remap(mapped(n)).json().toString().toByteArray(),key)))}
                }
            }
        }
        if(count>0)backupChanged(ctx,all().map{it.id})
        return count
    }
}
