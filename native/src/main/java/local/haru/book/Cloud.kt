package local.haru.book

import android.content.Context
import android.net.*
import androidx.work.*
import com.google.android.gms.auth.api.identity.*
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.json.*
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun driveRequest(email:String)=AuthorizationRequest.builder()
    .setAccount(android.accounts.Account(email,"com.google"))
    .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file"))).build()
private fun token(c:Context):String{
    val email=c.settings.getString("account",null)?:error("계정 연결 필요")
    val r=Tasks.await(Identity.getAuthorizationClient(c).authorize(driveRequest(email)),45,TimeUnit.SECONDS)
    return r.accessToken?:error("다시 연결 필요")
}
object ActivityPriority{
    @Volatile var foreground=false
    @Volatile var transfer=false
    val mutex=Mutex()
}
private fun sha(a:ByteArray)=MessageDigest.getInstance("SHA-256").digest(a).joinToString(""){"%02x".format(it)}
private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
private class Drive(val auth:String){
    private fun call(s:String,method:String="GET",body:ByteArray?=null,type:String="application/json"):ByteArray{
        val h=URL("https://www.googleapis.com"+s).openConnection() as HttpURLConnection
        try{
            h.connectTimeout=12000;h.readTimeout=30000;h.requestMethod=method
            h.setRequestProperty("Authorization","Bearer $auth")
            if(body!=null){
                h.setRequestProperty("Content-Type",type)
                h.doOutput=true;h.setFixedLengthStreamingMode(body.size);h.outputStream.use{it.write(body)}
            }
            val code=h.responseCode
            if(code==401)error("계정 재연결 필요")
            if(code==404)throw FileNotFoundException()
            if(code !in 200..299)throw IOException("Drive HTTP $code")
            return h.inputStream.use{it.readBytes()}
        }finally{h.disconnect()}
    }
    fun find(query:String):List<JSONObject>{
        val files=mutableListOf<JSONObject>()
        var page=""
        do{
            val url="/drive/v3/files?fields=nextPageToken,files(id,name,size,sha256Checksum,appProperties)&pageSize=1000&q="+enc("trashed=false and "+query)+page
            val obj=JSONObject(String(call(url)))
            val a=obj.getJSONArray("files")
            repeat(a.length()){files.add(a.getJSONObject(it))}
            page=obj.optString("nextPageToken").let{if(it.isBlank())"" else "&pageToken="+enc(it)}
        }while(page.isNotEmpty())
        return files
    }
    fun folder(create:Boolean):String{
        val list=find("mimeType='application/vnd.google-apps.folder' and appProperties has { key='haru' and value='backup5' }")
        if(list.isNotEmpty())return list.single().getString("id")
        check(create){"백업 폴더 없음"}
        val json=JSONObject().put("name","Haru Backup").put("mimeType","application/vnd.google-apps.folder").put("appProperties",JSONObject().put("haru","backup5"))
        return JSONObject(String(call("/drive/v3/files","POST",json.toString().toByteArray()))).getString("id")
    }
    fun put(folder:String,name:String,data:ByteArray,old:JSONObject?):JSONObject{
        val mime=if(name.endsWith(".jpg"))"image/jpeg" else "application/json"
        val fields="fields=id,name,size,sha256Checksum"
        val bytes=if(old!=null)call("/upload/drive/v3/files/"+old.getString("id")+"?uploadType=media&"+fields,"PATCH",data,mime)
        else{
            val meta=JSONObject().put("name",name).put("parents",JSONArray().put(folder))
            val bound="haru"+uid()
            val head="--$bound\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$bound\r\nContent-Type: $mime\r\n\r\n"
            call("/upload/drive/v3/files?uploadType=multipart&"+fields,"POST",head.toByteArray()+data+"\r\n--$bound--\r\n".toByteArray(),"multipart/related; boundary=$bound")
        }
        return JSONObject(String(bytes))
    }
    fun get(id:String):ByteArray{
        require(id.matches(Regex("[a-zA-Z0-9_-]+")))
        return call("/drive/v3/files/$id?alt=media")
    }
}
private fun network(c:Context):Boolean{
    val m=c.getSystemService(ConnectivityManager::class.java)
    val caps=m.getNetworkCapabilities(m.activeNetwork)?:return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)&&
        (!c.settings.getBoolean("wifi",true)||caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
}
private fun constraints(c:Context,verify:Boolean=false)=Constraints.Builder()
    .setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(verify).build()
fun scheduleBackup(c:Context,manual:Boolean=false){
    if(!manual&&!c.settings.getBoolean("auto",false))return
    val req=OneTimeWorkRequestBuilder<CloudWorker>().setInputData(workDataOf("manual" to manual))
        .setInitialDelay(if(manual)0L else 5L,TimeUnit.MINUTES).setConstraints(constraints(c)).build()
    WorkManager.getInstance(c).enqueueUniqueWork(if(manual)"manual5" else "write5",if(manual)ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,req)
}
fun dailyBackup(c:Context){
    val wm=WorkManager.getInstance(c)
    if(!c.settings.getBoolean("auto",false)){
        wm.cancelUniqueWork("daily5");wm.cancelUniqueWork("write5");return
    }
    wm.enqueueUniquePeriodicWork("daily5",ExistingPeriodicWorkPolicy.UPDATE,
        PeriodicWorkRequestBuilder<CloudWorker>(1,TimeUnit.DAYS).setConstraints(constraints(c)).setInitialDelay(1,TimeUnit.DAYS).build())
    scheduleBackup(c)
}
@Synchronized fun backupChanged(c:Context,ids:List<String>){
    val p=c.settings
    p.edit().putStringSet("dirty",p.getStringSet("dirty",emptySet()).orEmpty()+ids).putLong("generation",p.getLong("generation",0)+1).apply()
    scheduleBackup(c)
}
@Synchronized private fun completed(c:Context,generation:Long){
    if(c.settings.getLong("generation",0L)==generation)c.settings.edit().remove("dirty").apply()
}
private fun checkNetwork(c:Context){if(!network(c))throw IOException("네트워크 조건 대기")}
private suspend fun upload(c:Context,d:Drive,book:Book){
    val pref=c.settings
    val generation=pref.getLong("generation",0)
    val folder=d.folder(true)
    val files=d.find("'$folder' in parents").associateBy{it.getString("name")}.toMutableMap()
    val notes=book.all()
    val index=JSONArray()
    val indexName="haru-index.json"
    val known=mutableSetOf<String>()
    if(notes.isEmpty()&&files.containsKey(indexName)&&pref.getLong("success",0L)==0L)error("기존 백업을 먼저 복원하세요")
    suspend fun part(name:String,b:ByteArray){
        currentCoroutineContext().ensureActive();checkNetwork(c)
        val hash=sha(b)
        val old=files[name]
        val remote=if(old?.optString("sha256Checksum")==hash)old else d.put(folder,name,b,old)
        files[name]=remote
        index.put(JSONObject().put("name",name).put("id",remote.getString("id")).put("hash",hash))
    }
    notes.sortedBy{it.id}.forEachIndexed{i,n->
        val rev=JSONArray()
        suspend fun collect(note:Note){
            for(p in note.parts)if(p.pic.isNotBlank()&&known.add(p.pic))part("photo-${p.pic}.jpg",book.photo(p.pic))
        }
        collect(n)
        for((stamp,old)in book.history(n.id)){
            collect(old);rev.put(JSONObject().put("stamp",stamp).put("note",old.json()))
        }
        val payload=JSONObject().put("note",n.json()).put("history",rev).toString().toByteArray()
        part("${n.day}-${n.id}-${sha(payload).take(16)}.json",payload)
        pref.edit().putString("status","백업 중 · ${i+1}/${notes.size}").apply()
    }
    currentCoroutineContext().ensureActive()
    val raw=JSONObject().put("version",5).put("files",index).toString().toByteArray()
    val hash=sha(raw)
    val previous=files[indexName]
    if(previous?.optString("sha256Checksum")!=hash)files[indexName]=d.put(folder,indexName,raw,previous)
    val edit=pref.edit().putLong("success",System.currentTimeMillis()).putString("status","백업 완료")
        .putLong("used",files.values.sumOf{it.optLong("size")}).putString("indexId",files.getValue(indexName).getString("id"))
        .putString("indexHash",hash)
    if(pref.getString("indexHash",null)!=hash)edit.putInt("verified",0)
    edit.apply()
    completed(c,generation)
    WorkManager.getInstance(c).enqueueUniqueWork("check5",ExistingWorkPolicy.REPLACE,
        OneTimeWorkRequestBuilder<VerifyWorker>().setConstraints(constraints(c,true)).build())
}
suspend fun restoreCloud(c:Context,book:Book):Int=ActivityPriority.mutex.withLock{
    ActivityPriority.transfer=true
    val dir=File(c.cacheDir,uid())
    try{
        checkNetwork(c)
        val d=Drive(token(c));val folder=d.folder(false)
        val f=d.find("'$folder' in parents and name='haru-index.json'").single()
        val raw=d.get(f.getString("id"))
        val manifest=JSONObject(String(raw));require(manifest.getInt("version")==5)
        val files=manifest.getJSONArray("files");val notes=JSONArray();val rev=JSONArray()
        dir.mkdirs()
        for(i in 0 until files.length()){
            checkNetwork(c)
            val file=files.getJSONObject(i);val name=file.getString("name")
            val b=d.get(file.getString("id"));require(sha(b)==file.getString("hash"))
            if(name.endsWith(".jpg")){
                val id=name.removePrefix("photo-").removeSuffix(".jpg")
                File(dir,sha(id.toByteArray())).writeBytes(b)
            }else{
                val payload=JSONObject(String(b));notes.put(payload.getJSONObject("note"))
                val old=payload.getJSONArray("history")
                repeat(old.length()){rev.put(old.getJSONObject(it))}
            }
        }
        val obj=JSONObject().put("notes",notes).put("photos",JSONObject()).put("history",rev)
        book.restoreData(5,obj.toString()){File(dir,sha(it.toByteArray())).readBytes()}
    }finally{dir.deleteRecursively();ActivityPriority.transfer=false}
}
class CloudWorker(c:Context,p:WorkerParameters):CoroutineWorker(c,p){
    override suspend fun doWork()=withContext(Dispatchers.IO){
        val c=applicationContext;val s=c.settings
        if(!inputData.getBoolean("manual",false)&&!s.getBoolean("auto",false))return@withContext Result.success()
        ActivityPriority.mutex.withLock{
            ActivityPriority.transfer=true
            try{
                checkNetwork(c);s.edit().putString("status","백업 준비 중").apply()
                val d=Drive(token(c));Book(c).use{upload(c,d,it)}
                Result.success()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val why=when(e){
                    is IllegalStateException->e.message
                    is IOException->if(e.message?.startsWith("Drive HTTP")==true)e.message else "네트워크 또는 Wi-Fi 대기"
                    else->"드라이브 연결 확인 필요"
                }
                s.edit().putString("status","$why · 재시도 예정").apply()
                Result.retry()
            }finally{ActivityPriority.transfer=false}
        }
    }
}
class VerifyWorker(c:Context,p:WorkerParameters):CoroutineWorker(c,p){
    override suspend fun doWork()=withContext(Dispatchers.IO){
        val c=applicationContext;val s=c.settings
        val hash=s.getString("indexHash",null)?:return@withContext Result.success()
        fun pause()=ActivityPriority.foreground||ActivityPriority.transfer||!network(c)||isStopped||hash!=s.getString("indexHash",null)
        if(pause())return@withContext Result.retry()
        try{
            val d=Drive(token(c))
            val raw=d.get(s.getString("indexId","")!!)
            if(sha(raw)!=hash)throw FileNotFoundException()
            val files=JSONObject(String(raw)).getJSONArray("files")
            for(i in s.getInt("verified",0) until files.length()){
                if(pause())return@withContext Result.retry()
                val f=files.getJSONObject(i)
                val bytes=d.get(f.getString("id"))
                if(pause())return@withContext Result.retry()
                if(sha(bytes)!=f.getString("hash"))throw FileNotFoundException()
                s.edit().putInt("verified",i+1).apply()
                delay(350)
            }
            s.edit().putInt("verified",0).putString("audit","검사 완료").apply()
            Result.success()
        }catch(e:CancellationException){throw e}
        catch(e:FileNotFoundException){
            if(pause())return@withContext Result.retry()
            s.edit().putString("audit","백업 누락 또는 손상").apply()
            c.alert(22,"백업 파일이 없거나 내용이 다릅니다. 백업을 확인하세요.")
            Result.failure()
        }catch(e:Exception){Result.retry()}
    }
}
