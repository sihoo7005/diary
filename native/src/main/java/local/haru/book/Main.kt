package local.haru.book
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset

import android.app.DatePickerDialog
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
        locked=pref.contains("hash")
        if(!locked)job{reload()}
        setContent{App()}
    }
    override fun onStop(){
        super.onStop()
        if(pref.contains("hash")){locked=true;dialog="";biometric?.cancel()}
    }
    override fun onDestroy(){biometric?.cancel();super.onDestroy();scope.launch{pending?.join();worker.close()}}
    private fun unlock(){locked=false;if(notes.isEmpty())job{reload()}}
    private fun auth(){
        biometric?.cancel()
        val signal=CancellationSignal();biometric=signal
        BiometricPrompt.Builder(this).setTitle("하루 잠금 해제")
            .setNegativeButton("다른 방식",mainExecutor){_,_->}.build()
            .authenticate(signal,mainExecutor,object:BiometricPrompt.AuthenticationCallback(){
                override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
                    if(!signal.isCanceled)unlock()
                }
                override fun onAuthenticationError(code:Int,msg:CharSequence){if(!signal.isCanceled)toast(msg.toString())}
            })
    }
    private fun edit(n:Note?){
        base=n;draft=n?:Note(day=if(page==1)day else LocalDate.now())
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
    private val images=registerForActivityResult(OpenMultipleDocuments()){uris->
        external=false
        val n=draft
        if(uris.isNotEmpty()&&n!=null)job{
            val photos=withContext(worker){book.addPhotos(uris)}
            val parts=n.parts.toMutableList()
            val i=parts.indexOfFirst{it.id==focusId}.takeIf{it>=0}?:parts.lastIndex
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
        val primary by animateColorAsState(if(dark)lerp(hues[hue],Color.White,.52f) else hues[hue],tween(350))
        val bg by animateColorAsState(if(dark)Color(0xff131714) else Color(0xfff7f8f4),tween(350))
        val card by animateColorAsState(if(dark)Color(0xff222724) else Color.White,tween(350))
        val colors=orig.copy(primary=primary,onPrimary=if(dark)Color.Black else Color.White,
            background=bg,surface=card,surfaceContainer=card,secondaryContainer=primary.copy(alpha=.18f))
        MaterialTheme(colorScheme=colors){
            Surface(color=bg,modifier=Modifier.fillMaxSize()){
                Column(Modifier.safeDrawingPadding().imePadding()){
                    if(locked){
                        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                            Column(Modifier.padding(28.dp)){Password("잠금 해제")}
                        }
                    }else{
                        BackHandler(draft!=null||page!=0){if(draft!=null)finishEdit() else page=0}
                        val entry=draft
                        Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.TopCenter){
                            AnimatedContent(entry!=null,transitionSpec={
                                if(targetState)(slideInVertically(tween(300)){it}+fadeIn()) togetherWith fadeOut()
                                else fadeIn() togetherWith (slideOutVertically(tween(250)){it}+fadeOut())
                            }){editor->
                                Box(Modifier.widthIn(max=760.dp).fillMaxSize().padding(horizontal=18.dp)){
                                    if(editor){
                                        val last=remember{mutableStateOf(entry)}
                                        if(entry!=null)last.value=entry
                                        last.value?.let{n->key(n.id){Editor(n)}}
                                    }else Crossfade(page,animationSpec=tween(230)){p->
                                        when(p){0->Home();1->Calendar();3->Search();else->Settings()}
                                    }
                                }
                            }
                            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if(entry==null)NavigationBar(containerColor=card){
                            val labels=listOf("홈","기록","작성","검색","설정")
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
                    }
                }
            }
        }
    }
    @Composable fun Header(s:String){
        Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
            Text(s,fontSize=26.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
            if(pref.contains("hash"))IconButton(onClick={locked=true}){Icon(Icons.Default.Lock,"잠그기")}
        }
    }
    @Composable fun CardNote(n:Note,click:()->Unit={edit(n)}){
        Surface(onClick=click,enabled=!busy,shape=round,modifier=Modifier.fillMaxWidth()){
            Column(Modifier.padding(17.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(n.day.label()+"  "+n.time+"  ·  "+n.count+"자",fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
                Text(n.heading,fontSize=18.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(n.title.isNotBlank())Text(n.body.trim(),maxLines=2,overflow=TextOverflow.Ellipsis)
                val pictures=n.parts.count{it.pic.isNotEmpty()}
                if(pictures>0)Text("사진 ${pictures}장",fontSize=12.sp)
                if(n.tags.isNotEmpty()&&dialog=="")TagRow(n.tags)
            }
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
    @Composable fun Home(){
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
                        Button(onClick={edit(null)},enabled=!busy){Text("＋ 일기 쓰기")}
                    }
                }
            }
            item{Text("최근 기록  ·  ${active.size}",fontWeight=FontWeight.Bold)}
            entries(active)
        }
    }
    @Composable fun Search(){
        LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){
            item{Header("검색")}
            item{OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),placeholder={Text("제목, 내용, 날짜, #태그")},singleLine=true,
                trailingIcon={IconButton(onClick={query=""}){Icon(Icons.Default.Clear,"지우기")}})}
            item{TagRow(active.flatMap{it.tags}.distinct())}
            entries(active.filter{if(query.startsWith("#")&&query.length>1)query.drop(1) in it.tags else "${it.title} ${it.body} ${it.day}".contains(query,true)})
        }
    }
    @Composable fun Calendar(){
        var timeline by remember{mutableStateOf(false)}
        val a=active
        LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){
            item{Header("기록")}
            item{Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                FilterChip(!timeline,{timeline=false},{Text("달력")})
                FilterChip(timeline,{timeline=true},{Text("타임라인")})
                TextButton(onClick={day=LocalDate.now();timeline=false}){Text("오늘")}
            }}
            if(!timeline){
                item{
                    val totals=a.groupBy{it.day}.mapValues{it.value.sumOf{n->n.count}}
                    Surface(shape=round){
                        Column(Modifier.padding(10.dp).swipe{day=day.plusMonths(it.toLong())}){
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                                TextButton(onClick={day=day.minusMonths(1)}){Text("〈")}
                                Text("${day.year}년 ${day.monthValue}월",fontWeight=FontWeight.Bold)
                                TextButton(onClick={day=day.plusMonths(1)}){Text("〉")}
                            }
                            AnimatedContent(YearMonth.from(day),transitionSpec={
                                val dir=if(targetState>initialState)1 else -1
                                (slideInHorizontally(tween(260)){it*dir}+fadeIn()) togetherWith
                                    (slideOutHorizontally(tween(260)){-it*dir}+fadeOut())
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
                                                    val level=when{cnt==null->0f;cnt<100->.13f;cnt<300->.27f;cnt<700->.44f;else->.76f}
                                                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(11.dp)).background(color.copy(level))
                                                        .border(2.dp,if(day==date)color else Color.Transparent,RoundedCornerShape(11.dp))
                                                        .clickable{day=date},contentAlignment=Alignment.Center){
                                                        Text("$d",color=if(level>.6f)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                                                    }
                                                }
                                            }
                                        }}
                                    }
                                }
                            }
                            Text("본문 합계  ·  0–99  /  100–299  /  300–699  /  700자 이상",fontSize=11.sp)
                        }
                    }
                }
                item{TextButton(onClick={edit(null)},enabled=!busy){Text("${day.monthValue}월 ${day.dayOfMonth}일에 기록 추가  ＋")}}
            }
            entries(if(timeline)a else a.filter{it.day==day})
        }
    }
    @Composable fun Editor(n:Note){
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
                }){Text(n.day.label()+"  "+n.time)}
                Spacer(Modifier.weight(1f))
                TextButton(onClick={job{history=withContext(worker){book.history(n.id)};dialog="수정 이력"}}){Text("이력")}
            }
            LazyColumn(Modifier.weight(1f),state=list,verticalArrangement=Arrangement.spacedBy(8.dp)){
                item{
                    TextField(n.title,{change(n.copy(title=it))},Modifier.fillMaxWidth(),singleLine=true,
                        textStyle=TextStyle(fontSize=23.sp,fontWeight=FontWeight.Bold),placeholder={Text("제목 (선택)")},colors=fields(),enabled=!busy)
                }
                items(n.parts,key={it.id}){part->
                    if(part.pic.isNotEmpty()){
                        val image by produceState<ImageBitmap?>(null,part.pic){
                            value=withContext(worker){runCatching{book.bitmap(part.pic)?.asImageBitmap()}.getOrNull()}
                        }
                        Box(Modifier.fillMaxWidth()){
                            image?.let{Image(it,"첨부 사진",Modifier.fillMaxWidth().aspectRatio(it.width.toFloat()/it.height).clip(round))}
                                ?:Text("사진 불러오는 중")
                            FilledIconButton(onClick={change(n.copy(parts=n.parts-part))},modifier=Modifier.align(Alignment.TopEnd)){
                                Icon(Icons.Default.Close,"사진 제거")
                            }
                        }
                    }else{
                        var tf by remember{mutableStateOf(TextFieldValue(part.text))}
                        val value=if(tf.text==part.text)tf else TextFieldValue(part.text,TextRange((if(focusId==part.id)cursor else tf.selection.end).coerceIn(0,part.text.length)))
                        TextField(value,{v->
                            tf=v;focusId=part.id;cursor=v.selection.end
                            if(v.text!=part.text)change(n.copy(parts=n.parts.map{if(it.id==part.id)it.copy(text=v.text)else it}))
                        },Modifier.fillMaxWidth().onFocusChanged{if(it.isFocused){focusId=part.id;cursor=value.selection.end}},
                            enabled=!busy,colors=fields(),textStyle=TextStyle(fontSize=17.sp,lineHeight=30.sp),
                            minLines=if(n.parts.size==1)9 else 2,placeholder={Text(if(n.parts.size==1)"오늘의 이야기와 #태그" else "이어 쓰기")})
                    }
                }
                item{Spacer(Modifier.height(64.dp))}
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={external=true;images.launch(arrayOf("image/*"))},enabled=!busy){Text("＋ 사진")}
                TextButton(onClick={
                    val part=n.parts.find{it.id==focusId}?:n.parts.last()
                    val pos=cursor.coerceIn(0,part.text.length)
                    val prefix=part.text.take(pos)
                    val t=prefix+(if(prefix.isEmpty()||prefix.last().isWhitespace())"#" else " #")
                    cursor=t.length
                    change(n.copy(parts=n.parts.map{if(it==part)it.copy(text=t+it.text.drop(pos)) else it}))
                    scroll.launch{list.animateScrollToItem(n.parts.indexOf(part)+1)}
                }){Text("# 태그")}
                TextButton(onClick={redo.add(n);change(undo.removeAt(undo.lastIndex),false)},enabled=undo.isNotEmpty()&&!busy){Text("실행 취소")}
                TextButton(onClick={undo.add(n);change(redo.removeAt(redo.lastIndex),false)},enabled=redo.isNotEmpty()&&!busy){Text("다시 실행")}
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
            Text("앱 잠금",fontWeight=FontWeight.Bold)
            Text("잠금을 설정하면 앱을 벗어날 때 잠깁니다.",fontSize=13.sp)
            Row{
                TextButton(onClick={dialog="숫자 잠금"}){Text("숫자 4–6자리")}
                TextButton(onClick={dialog="비밀번호 설정"}){Text("비밀번호")}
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
            Text("기록 관리",fontWeight=FontWeight.Bold)
            listOf("휴지통","백업 저장","백업 복원").forEach{s->
                OutlinedButton(onClick={dialog=s},modifier=Modifier.fillMaxWidth(),enabled=!busy){Text(s)}
            }
            Text("하루 0.2  ·  기기 내 저장\n휴지통의 기록은 30일 후 앱을 열 때 삭제됩니다.\n삭제나 기기 변경 전 백업을 보관하세요.",fontSize=13.sp)
            Spacer(Modifier.height(20.dp))
        }
    }
    @Composable fun Password(mode:String){
        val login=mode=="잠금 해제"
        val pin=mode=="숫자 잠금"||login&&pref.getBoolean("pin",false)
        val twice=!login&&mode!="백업 복원"
        var p by remember(mode){mutableStateOf("")}
        var again by remember(mode){mutableStateOf("")}
        var error by remember(mode){mutableStateOf("")}
        Text(if(login)"하루." else mode,fontSize=24.sp,fontWeight=FontWeight.Bold)
        Text(when{login->if(pin)"숫자 잠금 해제" else "비밀번호를 입력하세요"
            mode=="백업 복원"->"기존 기록을 유지하며 백업을 추가합니다. 0.1 버전도 지원합니다."
            pin->"숫자 4–6자리"
            else->"8자 이상 · 잊으면 복구할 수 없습니다."},Modifier.padding(vertical=10.dp))
        repeat(if(twice)2 else 1){i->
            OutlinedTextField(if(i==0)p else again,{s->
                if(!pin||s.length<=6&&s.all{it in '0'..'9'})if(i==0)p=s else again=s
            },Modifier.fillMaxWidth(),singleLine=true,visualTransformation=PasswordVisualTransformation(),
                label={Text(if(i==1)"한 번 더 입력" else if(pin)"숫자" else "비밀번호")},
                keyboardOptions=KeyboardOptions(keyboardType=if(pin)KeyboardType.NumberPassword else KeyboardType.Password))
        }
        Text(error,color=MaterialTheme.colorScheme.error)
        Button(enabled=!busy,onClick={
            if(twice&&(p!=again||p.length<(if(pin)4 else 8)))error="길이와 일치 여부를 확인하세요."
            else if(login){
                if(System.currentTimeMillis()<pref.getLong("wait",0))error="잠시 후 다시 시도하세요."
                else job{
                    val correct=withContext(worker){MessageDigest.isEqual(derive(p,pref.getString("salt","")!!).encoded,pref.getString("hash","")!!.bytes())}
                    if(correct){pref.edit().remove("fails").remove("wait").apply();locked=false;reload()}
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
                pref.edit().putString("salt",s).putString("hash",hash).putBoolean("pin",pin).remove("fails").remove("wait").apply()
                dialog="";toast("잠금 설정 완료")
            }
        }){Text("확인")}
        if(login&&pref.getBoolean("bio",false))TextButton(onClick={auth()}){Text("생체 인증")}
    }
    @Composable fun Dialogs(){
        val mode=dialog
        AlertDialog(onDismissRequest={if(!busy)dialog=""},confirmButton={
            TextButton(onClick={dialog=""},enabled=!busy){Text("닫기")}
        },text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                when(mode){
                    "휴지통"->{
                        Text("휴지통 · 30일 보관")
                        val trash=notes.filter{it.deleted>0}
                        if(trash.isEmpty())Text("비어 있습니다.")
                        trash.forEach{n->
                            Text(n.heading,maxLines=2)
                            Row{
                                TextButton(onClick={job{withContext(worker){book.save(n.copy(deleted=0))};reload()}}){Text("복원")}
                                TextButton(onClick={target=n;dialog="영구 삭제"}){Text("영구 삭제")}
                            }
                        }
                    }
                    "수정 이력"->{
                        Text("이전 버전")
                        if(history.isEmpty())Text("저장된 이전 버전이 없습니다.")
                        history.forEach{(stamp,n)->
                            Text(Instant.ofEpochMilli(stamp).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm")))
                            CardNote(n){target=n;dialog="이 버전 복원"}
                        }
                    }
                    "잠금 끄기","영구 삭제","휴지통으로 이동","이 버전 복원"->{
                        Text("$mode 하시겠어요?")
                        if(mode=="영구 삭제")Text("이 기록과 수정 이력은 복구할 수 없습니다.")
                        if(mode=="이 버전 복원")Text(target!!.body,maxLines=12)
                        Button(onClick={
                            dialog=""
                            when(mode){
                                "잠금 끄기"->pref.edit().remove("hash").remove("salt").remove("bio").apply()
                                "영구 삭제"->job{withContext(worker){book.purge(listOf(target!!.id))};reload()}
                                "휴지통으로 이동"->finishEdit(trash=true)
                                else->{base=draft;change(target!!)}
                            }
                        }){Text("확인")}
                    }
                    else->Password(mode)
                }
            }
        })
    }
}
