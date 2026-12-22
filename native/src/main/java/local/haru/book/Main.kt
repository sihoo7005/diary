package local.haru.book
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset

import android.app.DatePickerDialog
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.relocation.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import android.hardware.biometrics.BiometricPrompt
import android.os.*
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.security.MessageDigest
import java.util.concurrent.Executors

fun Modifier.swipe(move:(Int)->Unit)=pointerInput(move){
    var dx=0f
    detectHorizontalDragGestures(onDragStart={dx=0f},onDragEnd={
        if(kotlin.math.abs(dx)>64.dp.toPx())move(if(dx<0)1 else -1)
    }){_,d->dx+=d}
}
val hues=listOf(0xff216b55,0xff4263ae,0xff8653a1,0xffaf4d67,0xffa65321,0xff44616a).map{Color(it)}
val round=RoundedCornerShape(22.dp)
fun LocalDate.label()="${year}년 ${monthValue}월 ${dayOfMonth}일 · ${"월화수목금토일"[dayOfWeek.value-1]}"
class Main:ComponentActivity(){
    private val book by lazy{Book(applicationContext)}
    private val pref by lazy{getSharedPreferences("haru",MODE_PRIVATE)}
    private val worker=Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var notes by mutableStateOf(listOf<Note>())
    private var page by mutableIntStateOf(0)
    private var draft by mutableStateOf<Note?>(null)
    private var dialog by mutableStateOf("")
    private var target by mutableStateOf<Note?>(null)
    private var locked by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var displayMode by mutableIntStateOf(0)
    private var hue by mutableIntStateOf(0)
    private var query by mutableStateOf("")
    private var day by mutableStateOf(LocalDate.now())
    private var history by mutableStateOf(listOf<Pair<Long,Note>>())
    private var pending:Job?=null
    private var saved by mutableStateOf("")
    private val undo=mutableStateListOf<Note>()
    private val redo=mutableStateListOf<Note>()
    private var base:Note?=null
    private var cursor by mutableIntStateOf(0)
    private var focusId by mutableStateOf("")
    private var external=false
    private var away:Long?=null
    private var attempted=false
    private var retries=0
    private var resumed=false
    private var authJob:Job?=null
    private var showPattern by mutableStateOf(true)
    private var exporting:Export?=null
    private val output=registerForActivityResult(CreateDocument("*/*")){uri->
        external=false
        val data=exporting;exporting=null
        if(uri!=null&&data!=null)job{
            withContext(worker){book.writeFile(uri,data)}
            toast("내보내기 완료")
        }
    }
    private var grace by mutableLongStateOf(0L)
    private var speed by mutableFloatStateOf(1.5f)
    private var suggest by mutableStateOf(true)
    private var zoom by mutableStateOf("")
    private var collapsed by mutableStateOf(false)
    private var timeline by mutableStateOf(false)
    
    private fun ms(n:Int)=if(speed==0f)0 else (n/speed).toInt()
    private var biometric:CancellationSignal?=null
    private var backupPin=""
    private val active get()=notes.filter{it.deleted==0L}.sortedWith(compareByDescending<Note>{it.day}.thenByDescending{it.time})
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    private fun job(action:suspend ()->Unit){
        if(busy)return
        busy=true
        scope.launch{
            try{action()}catch(e:Exception){toast("처리 실패 · 비밀번호, 파일 또는 저장 공간을 확인하세요")}
            finally{busy=false}
        }
    }
    private suspend fun reload(){
        notes=withContext(worker){
            val a=book.all()
            val old=a.filter{it.deleted>0&&it.deleted<System.currentTimeMillis()-2592000000L}.map{it.id}
            if(old.isNotEmpty())book.purge(old)
            a.filter{it.id !in old}
        }
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if(Build.VERSION.SDK_INT>=33)setRecentsScreenshotEnabled(false)
        displayMode=pref.getInt("displayMode",0);hue=pref.getInt("hue",0)
        showPattern=pref.getBoolean("showPattern",true);grace=pref.getLong("grace",0L);speed=pref.getFloat("speed",1.5f);suggest=pref.getBoolean("suggest",true)
        locked=pref.contains("hash")
        if(!locked)job{reload()}
        setContent{App()}
    }
    override fun onStop(){
        super.onStop()
        if(pref.contains("hash")&&!external){
            away=SystemClock.elapsedRealtime()
            if(grace==0L)lockNow()
            cancelAuth();attempted=false
        }
    }
    private fun lockNow(){ locked=true;attempted=false;retries=0;dialog="";zoom="" }
    override fun onStart(){
        super.onStart()
        away?.let{if(pref.contains("hash")&&SystemClock.elapsedRealtime()-it>=grace)lockNow()}
        away=null
    }
    override fun onResume(){super.onResume();resumed=true;autoAuth()}
    override fun onPause(){resumed=false;authJob?.cancel();super.onPause()}
    override fun onWindowFocusChanged(focused:Boolean){
        super.onWindowFocusChanged(focused)
        if(focused)autoAuth()
    }
    private fun cancelAuth(){
        authJob?.cancel()
        val token=biometric;biometric=null;token?.cancel()
    }
    private fun autoAuth(){
        if(!locked||!resumed||attempted||biometric!=null||!pref.getBoolean("bio",false))return
        authJob?.cancel()
        authJob=scope.launch{
            delay(if(retries==0)180L else 400L)
            if(locked&&resumed&&hasWindowFocus()&&!attempted)auth()
        }
    }
    override fun onDestroy(){cancelAuth();super.onDestroy();scope.launch{pending?.join();worker.close()}}
    private fun unlock(){locked=false;if(notes.isEmpty())job{reload()}}
    private fun auth(){
        if(!locked||!resumed||biometric!=null)return
        attempted=true
        val signal=CancellationSignal();biometric=signal
        BiometricPrompt.Builder(this).setTitle("하루 잠금 해제")
            .setNegativeButton("다른 방식",mainExecutor){_,_->if(biometric===signal)biometric=null}.build()
            .authenticate(signal,mainExecutor,object:BiometricPrompt.AuthenticationCallback(){
                override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
                    if(biometric!==signal)return
                    biometric=null
                    if(locked&&resumed)unlock()
                }
                override fun onAuthenticationError(code:Int,msg:CharSequence){
                    if(biometric!==signal)return
                    biometric=null
                    when(code){
                        5->if(retries++==0){attempted=false;autoAuth()}
                        10,13->Unit
                        else->toast(msg.toString())
                    }
                }
            })
    }
    private fun edit(n:Note?){
        base=n;draft=n?:Note(day=if(page==0&&!timeline)day else LocalDate.now())
        undo.clear();redo.clear();saved=if(n==null)"자동 저장" else "저장됨"
        focusId=draft!!.parts.last().id;cursor=draft!!.parts.last().text.length
    }
    private fun change(n:Note,track:Boolean=true){
        val old=draft?:return
        if(n==old)return
        if(track){undo.add(old);if(undo.size>100)undo.removeAt(0);redo.clear()}
        draft=n;saved="저장 중"
        val previous=base
        pending?.cancel()
        pending=scope.launch {
            delay(300)
            persist(n,previous)
        }
    }
    private suspend fun persist(n:Note,previous:Note?):Boolean{
        return try{
            withContext(worker){book.save(n,previous?.takeIf{it!=n})}
            notes=listOf(n)+notes.filterNot{it.id==n.id}
            if(draft==n){saved="저장됨";base=null}
            true
        }catch(c:CancellationException){throw c}catch(e:Exception){saved="저장 실패";toast("저장 실패");false}
    }
    private fun finishEdit(next:Note?=null,trash:Boolean=false){
        val n=draft?:return
        job{
            pending?.cancelAndJoin()
            val empty=notes.none{it.id==n.id}&&n==Note(id=n.id,day=n.day,time=n.time,parts=listOf(n.parts.first()))&&n.parts.first().text.isEmpty()&&n.parts.first().pic.isEmpty()
            val updated=if(trash)n.copy(deleted=System.currentTimeMillis()) else n
            if(!empty&&(saved!="저장됨"||trash)&&!persist(updated,base))return@job
            if(next!=null)edit(next) else {draft=null;undo.clear();redo.clear()}
        }
    }
    private val images=registerForActivityResult(PickMultipleVisualMedia()){uris->
        external=false
        val n=draft
        if(uris.isNotEmpty()&&n!=null)job{
            val photos=withContext(worker){book.addPhotos(uris)}
            val parts=n.parts.toMutableList()
            val i=parts.indexOfFirst{it.id==focusId&&it.pic.isEmpty()}.takeIf{it>=0}?:parts.lastIndex
            val part=parts.removeAt(i);val pos=cursor.coerceIn(0,part.text.length)
            val tail=Part(part.text.drop(pos))
            parts.addAll(i,listOf(part.copy(text=part.text.take(pos)))+photos+tail)
            change(n.copy(parts=parts));focusId=tail.id;cursor=0
        }
    }
    private val create=registerForActivityResult(CreateDocument("application/json")){u->
        external=false;val p=backupPin;backupPin=""
        if(u!=null&&p.isNotEmpty())job{withContext(worker){book.export(u,p)};toast("백업 완료")}
    }
    private val restore=registerForActivityResult(OpenDocument()){u->
        external=false;val p=backupPin;backupPin=""
        if(u!=null&&p.isNotEmpty())job{
            val count=withContext(worker){book.importFile(u,p)}
            reload();toast("${count}개 가져옴")
        }
    }
    @Composable fun App(){
        val dark=displayMode==2||displayMode==0&&isSystemInDarkTheme()
        val orig=if(dark)darkColorScheme() else lightColorScheme()
        val primary by animateColorAsState(if(dark)lerp(hues[hue],Color.White,.52f) else hues[hue],tween(ms(350)))
        val bg by animateColorAsState(if(dark)Color(0xff131714) else Color(0xfff7f8f4),tween(ms(350)))
        val card by animateColorAsState(if(dark)Color(0xff222724) else Color.White,tween(ms(350)))
        val colors=orig.copy(primary=primary,onPrimary=if(dark)Color.Black else Color.White,
            background=bg,surface=card,surfaceContainer=card,secondaryContainer=primary.copy(alpha=.18f))
        MaterialTheme(colorScheme=colors){
            Surface(color=bg,modifier=Modifier.fillMaxSize()){
                Column(Modifier.safeDrawingPadding().imePadding()){
                    if(locked){
                        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(28.dp)){Password("잠금 해제")}
                        }
                    }else{
                        BackHandler(draft!=null||page!=0){if(draft!=null)finishEdit() else page=0}
                        val entry=draft
                        Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.TopCenter){
                            AnimatedContent(entry!=null,transitionSpec={
                                if(targetState)(slideInVertically(tween(ms(300))){it}+fadeIn(tween(ms(200)))) togetherWith fadeOut(tween(ms(200)))
                                else fadeIn(tween(ms(200))) togetherWith (slideOutVertically(tween(ms(250))){it}+fadeOut(tween(ms(200))))
                            }){editor->
                                Box(Modifier.widthIn(max=760.dp).fillMaxSize().padding(horizontal=18.dp)){
                                    if(editor){
                                        val last=remember{mutableStateOf(entry)}
                                        if(entry!=null)last.value=entry
                                        last.value?.let{n->key(n.id){Editor(n)}}
                                    }else Crossfade(page,animationSpec=tween(ms(230))){p->
                                        when(p){0->Home();1->Stats();3->Search();else->Settings()}
                                    }
                                }
                            }
                            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if(entry==null)NavigationBar(containerColor=card){
                            val labels=listOf("홈","통계","작성","검색","설정")
                            val icons=listOf(Icons.Default.Home,Icons.Default.DateRange,Icons.Default.Add,Icons.Default.Search,Icons.Default.Settings)
                            repeat(5){i->
                                Box(Modifier.weight(1f),contentAlignment=Alignment.Center){
                                    if(i==2)FilledIconButton(onClick={edit(null)},enabled=!busy,modifier=Modifier.size(54.dp),shape=RoundedCornerShape(18.dp)){
                                        Icon(Icons.Default.Add,"새 일기",Modifier.size(30.dp))
                                    }else Column(Modifier.fillMaxWidth().clickable(enabled=!busy){page=i}.padding(vertical=8.dp),
                                        horizontalAlignment=Alignment.CenterHorizontally){
                                        val c=if(i==page)primary else colors.onSurfaceVariant
                                        Icon(icons[i],null,tint=c);Text(labels[i],fontSize=12.sp,color=c)
                                    }
                                }
                            }
                        }
                        if(dialog!="")Dialogs()
                        if(zoom!="")Viewer()
                    }
                }
            }
        }
    }
    @Composable fun Header(s:String){
        Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
            Text(s,fontSize=26.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
            if(pref.contains("hash"))IconButton(onClick={lockNow();autoAuth()}){Icon(Icons.Default.Lock,"잠그기")}
        }
    }
    @Composable fun CardNote(n:Note,click:()->Unit={edit(n)}){
        Surface(onClick=click,enabled=!busy,shape=round,modifier=Modifier.fillMaxWidth()){
            Column(Modifier.padding(17.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(mark((if(page==3&&query.isNotBlank()&&n.day.toString().contains(query))n.day.toString() else n.day.label())+"  ·  "+n.count+"자"),fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
                Text(mark(n.heading),fontSize=18.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(n.title.isNotBlank()||page==3)Text(mark(n.body.trim(),true),maxLines=2,overflow=TextOverflow.Ellipsis)
                val pictures=n.parts.count{it.pic.isNotEmpty()}
                if(pictures>0)Text("사진 ${pictures}장",fontSize=12.sp)
                if(n.tags.isNotEmpty()&&dialog=="")TagRow(n.tags)
            }
        }
    }
    @Composable fun mark(text:String,excerpt:Boolean=false):AnnotatedString {
        if(page!=3||query.isBlank())return AnnotatedString(text)
        val first=text.indexOf(query,ignoreCase=true)
        if(first<0)return AnnotatedString(text)
        val value=if(excerpt&&first>15)"…"+text.drop(first-12) else text
        val style=SpanStyle(background=MaterialTheme.colorScheme.primary.copy(.32f),fontWeight=FontWeight.Bold)
        return buildAnnotatedString{
            append(value)
            var i=value.indexOf(query,ignoreCase=true)
            while(i>=0){addStyle(style,i,i+query.length);i=value.indexOf(query,i+query.length,true)}
        }
    }
    @Composable fun TagRow(tags:List<String>){
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            tags.forEach{tag->SuggestionChip(onClick={query="#$tag";page=3},label={Text("#$tag")})}
        }
    }
    fun LazyListScope.entries(a:List<Note>){
        if(a.isEmpty())item{Text("아직 기록이 없어요.",Modifier.padding(12.dp))}
        items(a,key={it.id}){CardNote(it)}
    }
    @Composable fun Search(){
        LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){
            item{Header("검색")}
            item{OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),placeholder={Text("제목, 내용, 날짜, #태그")},singleLine=true,
                trailingIcon={IconButton(onClick={query=""}){Icon(Icons.Default.Clear,"지우기")}})}
            item{TagRow(rankTags(active).map{it.first})}
            entries(active.filter{if(query.startsWith("#")&&query.length>1)query.drop(1) in it.tags else "${it.title} ${it.body} ${it.day}".contains(query,true)})
        }
    }
    @Composable fun Home(){
        val a=active
        LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=20.dp)){
            item{Header("하루.")}
            item{
                Box(Modifier.fillMaxWidth().clip(round).background(MaterialTheme.colorScheme.primary.copy(.13f))){
                    val c=MaterialTheme.colorScheme.primary
                    Canvas(Modifier.matchParentSize()){
                        val w=size.width;val h=size.height
                        drawCircle(Color(0xffe7a35d),h*.125f,Offset(w*.81f,h*.32f))
                        for(i in 0..2)drawPath(Path().apply{
                            moveTo(w*.15f,h);quadraticBezierTo(w*.76f,h*(.14f+i*.31f),w,h*(.53f+i*.11f))
                            lineTo(w,h);close()
                        },c.copy(.23f+i*.19f))
                    }
                    Column(Modifier.padding(22.dp)){
                        Text(LocalDate.now().label(),fontSize=13.sp)
                        Text("오늘의 한 장",Modifier.padding(vertical=14.dp),fontSize=27.sp,fontWeight=FontWeight.Bold)
                        Button(onClick={day=LocalDate.now();edit(null)},enabled=!busy){Text("＋ 일기 쓰기")}
                    }
                }
            }

            item{Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                FilterChip(!timeline,{timeline=false},{Text("달력")})
                FilterChip(timeline,{timeline=true},{Text("타임라인")})
                TextButton(onClick={day=LocalDate.now();timeline=false}){Text("오늘")}
                if(!timeline)TextButton(onClick={collapsed=!collapsed}){Text(if(collapsed)"펼치기" else "접기")}
            }}
            if(!timeline){
                item{
                    val totals=counts(a)
                    Surface(shape=round){
                        if(!collapsed)Column(Modifier.padding(10.dp).swipe{day=day.plusMonths(it.toLong())}){
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                                TextButton(onClick={day=day.minusMonths(1)}){Text("〈")}
                                Text("${day.year}년 ${day.monthValue}월",fontWeight=FontWeight.Bold)
                                TextButton(onClick={day=day.plusMonths(1)}){Text("〉")}
                            }
                            AnimatedContent(YearMonth.from(day),transitionSpec={
                                val dir=if(targetState>initialState)1 else -1
                                (slideInHorizontally(tween(ms(260))){it*dir}+fadeIn(tween(ms(200)))) togetherWith
                                    (slideOutHorizontally(tween(ms(260))){-it*dir}+fadeOut(tween(ms(200))))
                            }){m->
                                Column{
                                    Row{for(t in "일월화수목금토")Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Text(t.toString(),fontSize=12.sp)}}
                                    val start=m.atDay(1).dayOfWeek.value%7
                                    repeat((start+m.lengthOfMonth()+6)/7){week->
                                        Row{repeat(7){i->
                                            val d=week*7+i-start+1
                                            Box(Modifier.weight(1f).height(42.dp).padding(2.dp)){
                                                if(d in 1..m.lengthOfMonth()){
                                                    val date=m.atDay(d);val cnt=totals[date]
                                                    val color=MaterialTheme.colorScheme.primary
                                                    val level=if(day==date).17f else 0f
                                                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(11.dp)).background(color.copy(level))
                                                        .border(2.dp,if(day==date)color else Color.Transparent,RoundedCornerShape(11.dp))
                                                        .clickable{day=date},contentAlignment=Alignment.Center){
                                                        Text("$d",color=if(date==LocalDate.now())color else MaterialTheme.colorScheme.onSurface,fontWeight=if(date==LocalDate.now())FontWeight.Bold else FontWeight.Normal)
                                                        if(cnt!=null)Box(Modifier.align(Alignment.BottomCenter).padding(bottom=3.dp).size(4.dp).background(color,CircleShape))
                                                    }
                                                }
                                            }
                                        }}
                                    }
                                }
                            }
                        }
                    }
                }
                item{TextButton(onClick={edit(null)},enabled=!busy){Text("${day.monthValue}월 ${day.dayOfMonth}일에 기록 추가  ＋")}}
            }
            entries(if(timeline)a else a.filter{it.day==day})
        }
    }
    @OptIn(ExperimentalFoundationApi::class)
    @Composable fun Editor(n:Note){
        val focused=n.parts.find{it.id==focusId}
        val text=if(focusId=="title")n.title else focused?.text.orEmpty()
        val partial=if(suggest)tagAt(text,cursor) else null
        val matches=if(partial==null)emptyList() else rankTags(active).filter{it.first.startsWith(partial,true)}
        val latest by rememberUpdatedState(n)
        val keyboard=WindowInsets.ime.getBottom(LocalDensity.current)
        var requestId by remember{mutableStateOf("")}
        fun insertTag(tag:String){
            val isTitle=focusId=="title"
            val part=focused?:n.parts.last()
            val raw=if(isTitle)n.title else part.text
            val pos=cursor.coerceIn(0,raw.length)
            val start=if(tag.isEmpty())pos else pos-(partial?.length?:0)-1
            val initial=raw.take(start)
            val prefix=if(initial.isNotEmpty()&&!initial.last().isWhitespace())" #" else "#"
            val tail=if(tag.isEmpty())raw.drop(pos) else raw.drop(pos).dropWhile{it.isLetterOrDigit()||it=='_'||it=='-'}.trimStart(' ')
            val first=initial+prefix+tag+(if(tag.isEmpty())"" else " ")
            cursor=first.length
            requestId=if(isTitle)"title" else part.id
            change(if(isTitle)n.copy(title=first+tail) else n.copy(parts=n.parts.map{if(it.id==part.id)part.copy(text=first+tail) else it}))
        }
        val list=rememberLazyListState()
        val scroll=rememberCoroutineScope()
        Column{
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={finishEdit()}){Icon(Icons.Default.ArrowBack,"돌아가기")}
                Text("$saved · ${n.count}자",Modifier.weight(1f),fontSize=12.sp)
                IconButton(onClick={dialog="휴지통으로 이동"}){Icon(Icons.Default.Delete,"휴지통")}
                Button(onClick={finishEdit()},enabled=!busy){Text("완료")}
            }
            Row(Modifier.fillMaxWidth().swipe{dir->
                val a=active;val idx=a.indexOfFirst{it.id==n.id}
                val next=if(idx>=0)a.getOrNull(idx+dir) else null
                if(next!=null)finishEdit(next) else toast("더 이상 기록이 없습니다")
            },verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={
                    DatePickerDialog(this@Main,{_,y,m,d->change(n.copy(day=LocalDate.of(y,m+1,d)))},n.day.year,n.day.monthValue-1,n.day.dayOfMonth).show()
                }){Text(n.day.label())}
                Spacer(Modifier.weight(1f))
                TextButton(onClick={job{history=withContext(worker){book.history(n.id)};dialog="수정 이력"}}){Text("이력")}
            }
            LazyColumn(Modifier.weight(1f),state=list,verticalArrangement=Arrangement.spacedBy(8.dp)){
                item{
                    var title by remember{mutableStateOf(TextFieldValue(n.title))}
                    val tr=remember{FocusRequester()}
                    LaunchedEffect(requestId,n.title){
                        if(requestId=="title"){title=TextFieldValue(n.title,TextRange(cursor.coerceIn(0,n.title.length)));tr.requestFocus();requestId=""}
                    }
                    TextField(if(title.text==n.title)title else TextFieldValue(n.title,TextRange(n.title.length)),{v->
                        title=v;focusId="title";cursor=v.selection.end
                        if(v.text!=n.title)change(n.copy(title=v.text))
                    },Modifier.fillMaxWidth().focusRequester(tr).onFocusChanged{if(it.isFocused){focusId="title";cursor=title.selection.end}},singleLine=true,
                        textStyle=TextStyle(fontSize=23.sp,fontWeight=FontWeight.Bold),placeholder={Text("제목 (선택)")},colors=fields(),enabled=!busy)
                }
                items(n.parts,key={it.id}){part->
                    if(part.pic.isNotEmpty()){
                        val image by produceState<ImageBitmap?>(null,part.pic){
                            value=withContext(worker){runCatching{book.bitmap(part.pic)?.asImageBitmap()}.getOrNull()}
                        }
                        var drag by remember{mutableFloatStateOf(0f)}
                        var dragging by remember{mutableStateOf(false)}
                        var startY by remember{mutableFloatStateOf(0f)}
                        LaunchedEffect(dragging){
                            while(dragging){
                                val y=startY+drag
                                if(y<90)list.scrollBy(-15f) else if(y>list.layoutInfo.viewportEndOffset-90)list.scrollBy(15f)
                                delay(16)
                            }
                        }
                        Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
                            Box(Modifier.fillMaxWidth(part.width/100f).graphicsLayer{alpha=if(dragging).55f else 1f}
                                .pointerInput(part.id){
                                    detectDragGesturesAfterLongPress(
                                        onDragStart={offset->
                                            startY=(list.layoutInfo.visibleItemsInfo.find{it.key==part.id}?.offset?:0)+offset.y
                                            drag=0f;dragging=true
                                        },
                                        onDragEnd={
                                            val y=startY+drag
                                            val targets=list.layoutInfo.visibleItemsInfo.filter{it.key!=part.id&&it.index>0&&it.index<=latest.parts.size}
                                            val hit=targets.minByOrNull{kotlin.math.abs(it.offset+it.size/2f-y)}
                                            if(hit!=null&&kotlin.math.abs(drag)>24.dp.toPx()){
                                                val seq=latest.parts.toMutableList()
                                                val other=seq[hit.index-1]
                                                if(other.pic.isNotEmpty()){
                                                    java.util.Collections.swap(seq,seq.indexOfFirst{it.id==part.id},hit.index-1)
                                                }else{
                                                    seq.removeAll{it.id==part.id}
                                                    seq.add(seq.indexOf(other)+if(y>hit.offset+hit.size/2)1 else 0,part)
                                                }
                                                change(latest.copy(parts=mergeBlocks(seq)))
                                            }
                                            dragging=false;drag=0f
                                        },onDragCancel={dragging=false;drag=0f}
                                    ){event,d->event.consume();drag+=d.y}
                                }.clickable{zoom=part.pic}){
                                image?.let{Image(it,"사진 · 길게 눌러 이동",Modifier.fillMaxWidth().aspectRatio(it.width.toFloat()/it.height).clip(round))}
                                    ?:Text("사진 불러오는 중")
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
                                listOf(25,50,75,100).forEach{w->FilterChip(w==part.width,{
                                    change(n.copy(parts=n.parts.map{if(it.id==part.id)part.copy(width=w) else it}))
                                },{Text("$w%")})}
                                IconButton(onClick={
                                    val merged=mergeBlocks(n.parts-part)
                                    if(merged.none{it.id==focusId}){focusId=merged.last().id;cursor=merged.last().text.length}
                                    change(n.copy(parts=merged))
                                }){Icon(Icons.Default.Delete,"사진 삭제",tint=MaterialTheme.colorScheme.error)}
                            }
                        }
                    }else{
                        var tf by remember{mutableStateOf(TextFieldValue(part.text))}
                        val value=if(tf.text==part.text)tf else TextFieldValue(part.text,TextRange((if(focusId==part.id)cursor else tf.selection.end).coerceIn(0,part.text.length)))
                        val bring=remember{BringIntoViewRequester()}
                        val req=remember{FocusRequester()}
                        var layout by remember{mutableStateOf<TextLayoutResult?>(null)}
                        LaunchedEffect(requestId,part.text){
                            if(requestId==part.id){
                                tf=TextFieldValue(part.text,TextRange(cursor.coerceIn(0,part.text.length)))
                                req.requestFocus();requestId=""
                            }
                        }
                        LaunchedEffect(keyboard,focusId,cursor,layout){
                            if(focusId==part.id&&keyboard>0){
                                delay(35)
                                val info=layout?:return@LaunchedEffect
                                val rect=info.getCursorRect(cursor.coerceIn(0,info.layoutInput.text.length))
                                bring.bringIntoView(Rect(rect.left,rect.top,rect.right+10f,rect.bottom+120f))
                            }
                        }
                        androidx.compose.foundation.text.BasicTextField(value,{v->
                            tf=v;focusId=part.id;cursor=v.selection.end
                            if(v.text!=part.text)change(n.copy(parts=n.parts.map{if(it.id==part.id)it.copy(text=v.text)else it}))
                        },Modifier.fillMaxWidth().bringIntoViewRequester(bring).focusRequester(req).onFocusChanged{if(it.isFocused){focusId=part.id;cursor=value.selection.end}},
                            enabled=!busy,onTextLayout={layout=it},textStyle=TextStyle(color=MaterialTheme.colorScheme.onSurface,fontSize=17.sp,lineHeight=30.sp),cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
                            minLines=if(n.parts.size==1)9 else 2,decorationBox={inner->
                                Box(Modifier.padding(12.dp)){
                                    if(part.text.isEmpty()&&n.parts.size==1)Text("오늘의 이야기와 #태그",color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    inner()
                                }
                            })
                    }
                }
                val linked=related(n,active)
                if(linked.isNotEmpty())item{Text("연결된 기록 · 오래된 순",fontWeight=FontWeight.Bold)}
                items(linked,key={"linked-"+it.id}){other->
                    val outgoing=other.id in n.links
                    val incoming=n.id in other.links
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f).clickable(enabled=!busy){finishEdit(other)}.padding(10.dp)){
                            Text(other.day.toString()+"  ·  "+when{incoming&&outgoing->"서로 연결";incoming->"이 글을 참조함";else->"이 글에서 연결"},fontSize=12.sp)
                            Text(other.heading,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                        if(outgoing)TextButton(onClick={change(n.copy(links=n.links-other.id))}){Text("해제")}
                    }
                }
                item{Spacer(Modifier.height(64.dp))}
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
                if(matches.isNotEmpty()){
                    matches.forEach{(tag,_)->TextButton(onClick={insertTag(tag)}){Text("#$tag")}}
                }else{
                TextButton(onClick={dialog="기록 연결"},enabled=!busy){Text("연결")}
                TextButton(onClick={external=true;images.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))},enabled=!busy){Text("＋ 사진")}
                TextButton(onClick={
                    insertTag("")
                    val idx=n.parts.indexOfFirst{it.id==focusId}
                    if(idx>=0)scroll.launch{list.animateScrollToItem(idx+1)}
                }){Text("# 태그")}
                TextButton(onClick={redo.add(n);change(undo.removeAt(undo.lastIndex),false)},enabled=undo.isNotEmpty()&&!busy){Text("실행 취소")}
                TextButton(onClick={undo.add(n);change(redo.removeAt(redo.lastIndex),false)},enabled=redo.isNotEmpty()&&!busy){Text("다시 실행")}
                }
            }
        }
    }
    @Composable fun fields()=TextFieldDefaults.colors(focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,
        focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent)
    @Composable fun Settings(){
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Header("설정")
            Text("화면 모드",fontWeight=FontWeight.Bold)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("시스템","라이트","다크").forEachIndexed{i,s->
                    FilterChip(displayMode==i,{displayMode=i;pref.edit().putInt("displayMode",i).apply()},{Text(s)})
                }
            }
            Text("포인트 색상",fontWeight=FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState())){
                hues.forEachIndexed{i,c->
                    FilledIconButton(onClick={hue=i;pref.edit().putInt("hue",i).apply()},colors=IconButtonDefaults.filledIconButtonColors(containerColor=c)){
                        if(i==hue)Icon(Icons.Default.Check,"선택됨",tint=Color.White)
                    }
                }
            }
            HorizontalDivider()
            Text("애니메이션 속도")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf(0f,.5f,.75f,1f,1.5f,2f,3f).forEach{v->
                    FilterChip(speed==v,{speed=v;pref.edit().putFloat("speed",v).apply()},{Text(if(v==0f)"끄기" else "$v×")})
                }
            }
            HorizontalDivider()
            Text("작성",fontWeight=FontWeight.Bold)
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("태그 자동완성",Modifier.weight(1f))
                Switch(suggest,{suggest=it;pref.edit().putBoolean("suggest",it).apply()})
            }
            HorizontalDivider()
            Text("보안 · 앱 잠금",fontWeight=FontWeight.Bold)
            Text("잠금 유예 시간")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf(0L,10L,30L,60L,300L,600L).forEach{v->
                    FilterChip(grace==v*1000,{grace=v*1000;pref.edit().putLong("grace",grace).apply()},
                        {Text(when{v==0L->"즉시";v<60->"${v}초";else->"${v/60}분"})})
                }
            }
            Text("사진·백업 파일 선택은 잠금에서 제외됩니다.",fontSize=13.sp)
            Row{
                TextButton(onClick={dialog="숫자 잠금"}){Text("숫자 4–6자리")}
                TextButton(onClick={dialog="비밀번호 설정"}){Text("비밀번호")}
                TextButton(onClick={dialog="패턴 설정"}){Text("패턴")}
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("패턴 경로 표시",Modifier.weight(1f))
                Switch(showPattern,{showPattern=it;pref.edit().putBoolean("showPattern",it).apply()})
            }
            if(pref.contains("hash")){
                var bio by remember{mutableStateOf(pref.getBoolean("bio",false))}
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("기기 생체 인증",Modifier.weight(1f))
                    Switch(bio,{bio=it;pref.edit().putBoolean("bio",it).apply()})
                }
                TextButton(onClick={dialog="잠금 끄기"}){Text("잠금 끄기")}
            }
            HorizontalDivider()
            Text("데이터 관리",fontWeight=FontWeight.Bold)
            listOf("휴지통","백업 저장","백업 복원","내보내기").forEach{s->
                OutlinedButton(onClick={dialog=s},modifier=Modifier.fillMaxWidth(),enabled=!busy){Text(s)}
            }
            HorizontalDivider()
            Text("앱 정보",fontWeight=FontWeight.Bold)
            Text("하루 0.4  ·  기기 내 저장\n휴지통의 기록은 30일 후 앱을 열 때 삭제됩니다.\n삭제나 기기 변경 전 백업을 보관하세요.",fontSize=13.sp)
            Spacer(Modifier.height(20.dp))
        }
    }
    @Composable fun Password(mode:String){
        val login=mode=="잠금 해제"
        val pattern=mode=="패턴 설정"||login&&pref.getBoolean("pattern",false)
        val pin=mode=="숫자 잠금"||login&&pref.getBoolean("pin",false)
        val twice=!login&&mode!="백업 복원"
        var p by remember(mode){mutableStateOf("")}
        var again by remember(mode){mutableStateOf("")}
        var error by remember(mode){mutableStateOf("")}
        fun submit(){
            if(busy)return
            if(twice&&(p!=again||p.length<(if(pin||pattern)4 else 8)))error="길이와 일치 여부를 확인하세요."
            else if(login){
                if(System.currentTimeMillis()<pref.getLong("wait",0))error="잠시 후 다시 시도하세요."
                else job{
                    val correct=withContext(worker){MessageDigest.isEqual(derive(p,pref.getString("salt","")!!).encoded,pref.getString("hash","")!!.bytes())}
                    if(correct){cancelAuth();pref.edit().remove("fails").remove("wait").apply();locked=false;reload()}
                    else{
                        val fails=pref.getInt("fails",0)+1
                        pref.edit().putInt("fails",fails).putLong("wait",System.currentTimeMillis()+if(fails>=5)30000L else 0L).apply()
                        error=if(fails>=5)"30초 후 다시 시도하세요." else "일치하지 않습니다."
                    }
                }
            }else if(mode.startsWith("백업")){
                backupPin=p;external=true;dialog=""
                if(twice)create.launch("Haru-${LocalDate.now()}.json") else restore.launch(arrayOf("*/*"))
            }else job{
                val s=salt();val hash=withContext(worker){derive(p,s).encoded.b64()}
                pref.edit().putString("salt",s).putString("hash",hash).putBoolean("pattern",pattern).putBoolean("pin",pin).remove("fails").remove("wait").apply()
                dialog="";toast("잠금 설정 완료")
            }
        }
        Text(if(login)"하루." else mode,fontSize=24.sp,fontWeight=FontWeight.Bold)
        if(pattern){
            var confirming by remember(mode){mutableStateOf(false)}
            Text(if(login)"패턴을 그려 주세요" else if(confirming)"같은 패턴을 한 번 더 그려 주세요" else "점 4개 이상을 연결하세요")
            PatternPad(showPattern){v->
                error=""
                when{
                    v.length<4->error="점 4개 이상을 연결하세요."
                    login->{p=v;submit()}
                    !confirming->{p=v;confirming=true}
                    else->{again=v;if(again!=p){error="패턴이 다릅니다. 다시 설정하세요.";p="";again="";confirming=false}else error="패턴이 일치합니다."}
                }
            }
            if(!login)TextButton(onClick={p="";again="";error="";confirming=false}){Text("다시 그리기")}
        }else{
        Text(when{login->if(pin)"숫자 잠금 해제" else "비밀번호를 입력하세요"
            mode=="백업 복원"->"기존 기록을 유지하며 백업을 추가합니다. 0.1 버전도 지원합니다."
            pin->"숫자 4–6자리"
            else->"8자 이상 · 잊으면 복구할 수 없습니다."},Modifier.padding(vertical=10.dp))
        repeat(if(twice)2 else 1){i->
            OutlinedTextField(if(i==0)p else again,{s->
                if(!pin||s.length<=6&&s.all{it in '0'..'9'})if(i==0)p=s else again=s
            },Modifier.fillMaxWidth().onPreviewKeyEvent{event->
                if((event.key==Key.Enter||event.key==Key.NumPadEnter)&&(login||!twice||i==1)){
                    if(event.type==KeyEventType.KeyUp)submit()
                    true
                }else false
            },singleLine=true,visualTransformation=PasswordVisualTransformation(),
                label={Text(if(i==1)"한 번 더 입력" else if(pin)"숫자" else "비밀번호")},
                keyboardOptions=KeyboardOptions(keyboardType=if(pin)KeyboardType.NumberPassword else KeyboardType.Password,
                    imeAction=if(twice&&i==0)ImeAction.Next else ImeAction.Done),
                keyboardActions=KeyboardActions(onDone={submit()}))
        }
        }
        Text(error,color=if(error=="패턴이 일치합니다.")MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.End){
            if(!login)TextButton(onClick={dialog=""},enabled=!busy){Text("취소")}
            else if(pref.getBoolean("bio",false))TextButton(onClick={auth()}){Text("생체 인증")}
            Spacer(Modifier.width(8.dp))
            if(!pattern||!login)Button(enabled=!busy&&(!pattern||p.length>=4&&again==p),onClick={submit()}){Text(when(mode){"백업 저장"->"저장";"백업 복원"->"복원";"잠금 해제"->"확인";else->"설정"})}
        }
    }
    @Composable fun Dialogs(){
        val mode=dialog
        if(mode=="기록 연결"||mode=="내보내기"){SelectNotes(mode=="기록 연결");return}
        AlertDialog(onDismissRequest={if(!busy)dialog=""},confirmButton={
            if(mode=="휴지통"||mode=="수정 이력")TextButton(onClick={dialog=""},enabled=!busy){Text("닫기")}
        },text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                when(mode){
                    "휴지통"->{
                        Text("휴지통 · 30일 보관")
                        val trash=notes.filter{it.deleted>0}
                        if(trash.isEmpty())Text("비어 있습니다.")
                        trash.forEach{n->
                            Text(n.heading,maxLines=2)
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                                TextButton(onClick={job{withContext(worker){book.save(n.copy(deleted=0))};reload()}}){Text("복원")}
                                TextButton(onClick={target=n;dialog="영구 삭제"}){Text("영구 삭제",color=MaterialTheme.colorScheme.error)}
                            }
                        }
                    }
                    "수정 이력"->{
                        Text("이전 버전")
                        if(history.isEmpty())Text("저장된 이전 버전이 없습니다.")
                        history.forEach{(stamp,n)->
                            Text(Instant.ofEpochMilli(stamp).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy.MM.dd")))
                            CardNote(n){target=n;dialog="이 버전 복원"}
                        }
                    }
                    "잠금 끄기","영구 삭제","휴지통으로 이동","이 버전 복원"->{
                        Text("$mode 하시겠어요?")
                        if(mode=="영구 삭제")Text("이 기록과 수정 이력은 복구할 수 없습니다.")
                        if(mode=="이 버전 복원")Text(target!!.body,maxLines=12)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={dialog=""},enabled=!busy){Text("취소")}
                        Button(colors=if(mode=="영구 삭제"||mode=="휴지통으로 이동")ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),onClick={
                            dialog=""
                            when(mode){
                                "잠금 끄기"->pref.edit().remove("hash").remove("pattern").remove("salt").remove("bio").apply()
                                "영구 삭제"->job{withContext(worker){book.purge(listOf(target!!.id))};reload()}
                                "휴지통으로 이동"->finishEdit(trash=true)
                                else->{base=draft;change(target!!)}
                            }
                        }){Text(when(mode){"이 버전 복원"->"복원";"휴지통으로 이동"->"이동";else->mode})}
                        }
                    }
                    else->Password(mode)
                }
            }
        })
    }
    @Composable fun Stats(){
        var annual by remember{mutableStateOf(false)}
        var m by remember{mutableStateOf(YearMonth.now())}
        val year=active.filter{it.day.year==m.year}
        val list=if(annual)year else year.filter{it.day.monthValue==m.monthValue}
        val totals=counts(list);val sum=totals.values.sum()
        val color=MaterialTheme.colorScheme.primary
        fun offset(i:Int){m=if(annual)m.plusYears(i.toLong()) else m.plusMonths(i.toLong())}
        Column(Modifier.verticalScroll(rememberScrollState()).swipe{offset(it)},verticalArrangement=Arrangement.spacedBy(12.dp)){
            Header("통계")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={offset(-1)}){Text("〈")}
                Text(if(annual)"${m.year}년" else "${m.year}년 ${m.monthValue}월",fontSize=19.sp)
                TextButton(onClick={offset(1)}){Text("〉")}
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilterChip(!annual,{annual=false},{Text("월간")})
                FilterChip(annual,{annual=true},{Text("연간")})
            }
            Surface(shape=round){
                Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Text("작성 ${totals.size}일   ·   기록 ${list.size}개",fontWeight=FontWeight.Bold)
                    Text("총 ${sum}자   ·   편당 평균 ${sum/list.size.coerceAtLeast(1)}자")
                    if(annual)repeat(4){r->
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            repeat(3){i->Column(Modifier.weight(1f)){Heat(YearMonth.of(m.year,r*3+i+1),totals,true)}}
                        }
                    } else Heat(m,totals,false)
                    Text("일별 본문 글자 수",fontSize=13.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState())){
                        listOf(0,100,300,700).forEach{n->
                            Box(Modifier.padding(4.dp).size(14.dp).background(color.copy(density(n)),CircleShape))
                            Text("$n+    ",fontSize=12.sp)
                        }
                    }
                }
            }
            Text("태그별 기록 비율",fontWeight=FontWeight.Bold)
            if(rankTags(list).isEmpty())Text("이 기간에 사용한 태그가 없습니다.")
            rankTags(list).forEach{(tag,n)->
                Text("#$tag   ·   ${n}개   ${n*100/list.size}%")
                LinearProgressIndicator(progress={n.toFloat()/list.size},modifier=Modifier.fillMaxWidth())
            }
            Text("요일별 기록 수",fontWeight=FontWeight.Bold)
            Bars((1..7).map{i->list.count{it.day.dayOfWeek.value==i}},"월화수목금토일".map{it.toString()})
            Text("${m.year}년 월별 글자 수",fontWeight=FontWeight.Bold)
            Bars((1..12).map{i->year.filter{it.day.monthValue==i}.sumOf{it.count}},(1..12).map{"${it}월"})
            Spacer(Modifier.height(24.dp))
        }
    }
    @Composable fun Heat(m:YearMonth,totals:Map<LocalDate,Int>,mini:Boolean){
        val start=m.atDay(1).dayOfWeek.value%7
        if(mini)Text("${m.monthValue}월",fontSize=12.sp)
        else Row{for(s in "일월화수목금토")Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Text("$s",fontSize=12.sp)}}
        val c=MaterialTheme.colorScheme.primary
        repeat(6){r->
            Row{repeat(7){i->
                val d=r*7+i-start+1
                Box(Modifier.weight(1f).height(if(mini)13.dp else 37.dp).padding(1.dp)){
                    if(d in 1..m.lengthOfMonth()){
                        val date=m.atDay(d);val a=density(totals[date])
                        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)).background(if(a==0f)MaterialTheme.colorScheme.onSurface.copy(.045f) else c.copy(a))
                            .clickable{day=date;timeline=false;collapsed=false;page=0},contentAlignment=Alignment.Center){
                            if(!mini)Text("$d",color=if(a>.6f)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }}
        }
    }
    @Composable fun Bars(values:List<Int>,labels:List<String>){
        val high=values.max().coerceAtLeast(1)
        var picked by remember(values,labels){mutableIntStateOf(-1)}
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Bottom){
            values.forEachIndexed{i,n->Column(Modifier.weight(1f).clickable{picked=i}.padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally){
                val color=MaterialTheme.colorScheme.primary
                Box(Modifier.fillMaxWidth(.59f).height((84f*n/high+1).dp).background(color.copy(if(picked<0||picked==i)1f else .45f),RoundedCornerShape(4.dp)))
                Text(if(values.size==12)labels[i].removeSuffix("월") else labels[i],fontSize=11.sp,maxLines=1)
            }}
        }
        Text(if(picked in labels.indices)labels[picked]+(if(values.size==7)"요일" else "")+" · "+String.format("%,d",values[picked])+(if(values.size==7)"개" else "자") else "막대를 누르면 수치가 표시됩니다.",fontSize=13.sp)
    }
    @Composable fun Viewer(){
        val id=zoom
        val bmp by produceState<ImageBitmap?>(null,id){value=withContext(worker){runCatching{book.bitmap(id)?.asImageBitmap()}.getOrNull()}}
        var scale by remember{mutableFloatStateOf(1f)}
        var pan by remember{mutableStateOf(Offset.Zero)}
        Dialog({zoom=""},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
            Box(Modifier.fillMaxSize().background(Color.Black)){
                bmp?.let{b->Image(b,"확대 사진",Modifier.fillMaxSize().pointerInput(id){
                    detectTransformGestures{_,delta,factor,_->
                        scale=(scale*factor).coerceIn(1f,6f)
                        val x=size.width*(scale-1)/2;val y=size.height*(scale-1)/2
                        pan=Offset((pan.x+delta.x).coerceIn(-x,x),(pan.y+delta.y).coerceIn(-y,y))
                    }
                }.graphicsLayer{scaleX=scale;scaleY=scale;translationX=pan.x;translationY=pan.y})}
                IconButton(onClick={zoom=""},modifier=Modifier.align(Alignment.TopEnd).safeDrawingPadding()){
                    Icon(Icons.Default.Close,"닫기",tint=Color.White)
                }
            }
        }
    }
    @Composable fun SelectNotes(link:Boolean){
        val n=draft
        val options=remember(notes,link){active.filterNot{link&&it.id==n?.id}}
        var chosen by remember{mutableStateOf(if(link)n?.links.orEmpty().toSet() else emptySet<String>())}
        var term by remember{mutableStateOf("")}
        var format by remember{mutableStateOf("md")}
        var pics by remember{mutableStateOf(false)}
        val filtered=options.filter{"${it.day} ${it.title} ${it.body}".contains(term,true)}
        Dialog({dialog=""},properties=DialogProperties(usePlatformDefaultWidth=false)){
            Surface(shape=round,modifier=Modifier.safeDrawingPadding().imePadding().padding(12.dp).widthIn(max=580.dp).fillMaxHeight(.94f)){
                Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(if(link)"기록 연결" else "내보내기",fontSize=21.sp,fontWeight=FontWeight.Bold)
                    OutlinedTextField(term,{term=it},Modifier.fillMaxWidth(),singleLine=true,placeholder={Text("제목, 본문, 날짜 검색")})
                    LazyColumn(Modifier.weight(1f)){
                        if(!link)item{
                            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                listOf("md","pdf","json").forEach{f->
                                    FilterChip(f==format,{format=f},{Text(if(f=="md")"Markdown" else f.uppercase())})
                                }
                            }
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Text("사진 포함",Modifier.weight(1f));Switch(pics,{pics=it})
                            }
                            Text("암호화되지 않은 파일입니다. 보관 장소에 유의하세요.",fontSize=13.sp,color=MaterialTheme.colorScheme.error)
                            Row{
                                TextButton(onClick={chosen=options.map{it.id}.toSet()}){Text("전체 선택")}
                                TextButton(onClick={chosen=emptySet()}){Text("선택 해제")}
                            }
                        }
                        if(filtered.isEmpty())item{Text("표시할 기록이 없습니다.")}
                        items(filtered,key={it.id}){o->
                            val checked=o.id in chosen
                            Row(Modifier.fillMaxWidth().clickable{chosen=if(checked)chosen-o.id else chosen+o.id}.padding(vertical=10.dp),
                                verticalAlignment=Alignment.CenterVertically){
                                Checkbox(checked,null)
                                Column(Modifier.weight(1f).padding(start=12.dp)){
                                    Text(o.day.label(),fontSize=12.sp)
                                    Text(o.heading,maxLines=1,overflow=TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.End){
                        Text("${chosen.size}개",Modifier.weight(1f))
                        TextButton(onClick={dialog=""}){Text("취소")}
                        Button(enabled=!busy&&(link||chosen.isNotEmpty()),onClick={
                            dialog=""
                            if(link&&n!=null)change(n.copy(links=chosen.toList()))
                            else {
                                exporting=Export(options.filter{it.id in chosen},format,pics)
                                external=true
                                try{output.launch("Haru-${LocalDate.now()}.$format")}
                                catch(e:Exception){external=false;exporting=null;toast("저장 위치를 열 수 없습니다")}
                            }
                        }){Text(if(link)"적용" else "저장")}
                    }
                }
            }
        }
    }
    @Composable fun PatternPad(visible:Boolean,submit:(String)->Unit){
        val action by rememberUpdatedState(submit)
        var path by remember{mutableStateOf("")}
        var end by remember{mutableStateOf(Offset.Zero)}
        val c=MaterialTheme.colorScheme.primary
        val dim=MaterialTheme.colorScheme.onSurface.copy(.38f)
        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            Canvas(Modifier.widthIn(max=300.dp).fillMaxWidth().aspectRatio(1f).pointerInput(busy){
                if(busy)return@pointerInput
                awaitEachGesture{
                    val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                    down.consume()
                    val step=size.width/3f
                    fun hit(pt:Offset){
                        for(i in 0..8){
                            val center=Offset((i%3+.5f)*step,(i/3+.5f)*step)
                            if((pt-center).getDistance()<step*.34f)path=addPoint(path,i)
                        }
                        end=pt
                    }
                    path="";hit(down.position)
                    while(true){
                        val e=awaitPointerEvent(PointerEventPass.Initial)
                        val finger=e.changes.firstOrNull{it.id==down.id}?:break
                        val up=finger.changedToUp()
                        finger.consume()
                        if(!finger.pressed){
                            if(up&&path.isNotEmpty())action(path)
                            break
                        }
                        hit(finger.position)
                    }
                    path=""
                }
            }){
                val step=size.width/3f
                fun point(i:Int)=Offset((i%3+.5f)*step,(i/3+.5f)*step)
                if(visible)path.forEachIndexed{i,ch->
                    drawLine(c,point(ch.digitToInt()),if(i==path.lastIndex)end else point(path[i+1].digitToInt()),4.dp.toPx(),StrokeCap.Round)
                }
                repeat(9){i->
                    val used=visible&&i.digitToChar() in path
                    drawCircle(if(used)c else dim,if(used)10.dp.toPx() else 6.dp.toPx(),point(i))
                }
            }
        }
    }
}
