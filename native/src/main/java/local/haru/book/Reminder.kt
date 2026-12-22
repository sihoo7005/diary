package local.haru.book

import android.app.*
import android.content.*
import android.os.Build
import java.time.*

val Context.settings get()=getSharedPreferences("haru",Context.MODE_PRIVATE)
fun Context.alert(id:Int,text:String,route:String=""){
    val manager=getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel("haru","하루",NotificationManager.IMPORTANCE_DEFAULT))
    if(!manager.areNotificationsEnabled())return
    val pi=PendingIntent.getActivity(this,id,Intent(this,Main::class.java).setAction("haru.open").putExtra("route",route)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    manager.notify(id,Notification.Builder(this,"haru").setContentTitle("하루").setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentText(text).setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(pi).build())
}
class Reminder:BroadcastReceiver(){
    override fun onReceive(c:Context,i:Intent){
        val pending=goAsync()
        Thread{
            try{
                val now=LocalDate.now()
                val all=Book(c).use{it.all()}
                val s=c.settings
                if(i.action=="haru.daily"&&s.getBoolean("daily",false)&&s.getLong("sent",-1)!=now.toEpochDay()){
                    if(!s.getBoolean("skip",true)||all.none{it.day==now&&it.deleted==0L})c.alert(21,"오늘의 이야기를 남겨 보세요.","new")
                    s.edit().putLong("sent",now.toEpochDay()).apply()
                }
                checkRelease(c,all)
            }finally{pending.finish()}
        }.start()
    }
}
fun checkRelease(c:Context,all:List<Note>){
    val s=c.settings
    all.filter{it.until>0&&!it.sealedNow()&&it.deleted==0L}.forEach{
        val k="opened."+it.id
        if(s.getLong(k,0)!=it.until){
            if(s.getBoolean("release",false))c.alert(it.id.hashCode(),"봉인이 해제된 기록이 있습니다.",it.id)
            s.edit().putLong(k,it.until).apply()
        }
    }
    plan(c,all)
}
fun plan(c:Context,all:List<Note>){
    val s=c.settings
    val am=c.getSystemService(AlarmManager::class.java)
    fun set(action:String,t:ZonedDateTime?){
        val pi=PendingIntent.getBroadcast(c,0,Intent(c,Reminder::class.java).setAction(action),PendingIntent.FLAG_IMMUTABLE)
        if(t==null)am.cancel(pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,t.toInstant().toEpochMilli(),pi)
    }
    val now=ZonedDateTime.now()
    val minutes=s.getInt("minutes",1260)
    val today=now.withHour(minutes/60).withMinute(minutes%60).withSecond(0).withNano(0)
    set("haru.daily",if(!s.getBoolean("daily",false))null else if(today>now)today else today.plusDays(1))
    val next=all.filter{it.deleted==0L&&it.sealedNow()}.minOfOrNull{it.until}
    set("haru.opened",if(!s.getBoolean("release",false)||next==null)null else LocalDate.ofEpochDay(next).atStartOfDay(now.zone))
}
