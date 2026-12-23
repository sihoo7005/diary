package local.haru.book

import java.time.LocalDate

fun mergeBlocks(parts:List<Part>):List<Part>{
    val result=mutableListOf<Part>()
    for(p in parts){
        val last=result.lastOrNull()
        if(last!=null&&last.pic.isEmpty()&&p.pic.isEmpty())
            result[result.lastIndex]=last.copy(text=last.text+p.text)
        else result.add(p)
    }
    if(result.lastOrNull()?.pic!="")result.add(Part())
    return result
}
fun rankTags(notes:List<Note>)=notes.flatMap{it.tags}.groupingBy{it}.eachCount().toList().sortedByDescending{it.second}
fun tagAt(t:String,pos:Int):String?{
    if(pos !in 1..t.length)return null
    return Regex("""(?:^|\s)#([\p{L}\p{N}_-]*)$""").find(t.take(pos))?.groupValues?.get(1)
}
fun density(count:Int?)=when{count==null->0f;count<100->.14f;count<300->.29f;count<700->.48f;else->.83f}
fun counts(notes:List<Note>):Map<LocalDate,Int> = notes.groupBy{it.day}.mapValues{it.value.sumOf{n->n.count}}
fun related(note:Note,notes:List<Note>)=notes.filter{
    it.deleted==0L&&it.id!=note.id&&(it.id in note.links||note.id in it.links)
}.sortedWith(compareBy<Note>{it.day}.thenBy{it.time})

fun addPoint(path:String,next:Int):String{
    if(next !in 0..8||next.digitToChar() in path)return path
    val last=path.lastOrNull()?.digitToInt()?:return next.toString()
    val mx=last%3+next%3
    val my=last/3+next/3
    if(mx%2==0&&my%2==0){
        val mid=my/2*3+mx/2
        if(mid.digitToChar() !in path)return path+mid+next
    }
    return path+next
}

fun memoRange(m:Memo,part:Part,parts:List<Part>):IntRange?{
    if(m.quote.isEmpty()||part.pic.isNotEmpty())return null
    val original=parts.find{it.id==m.block&&it.text.contains(m.quote)}
    val anchor=original?:parts.singleOrNull{it.text.contains(m.quote)}?:return null
    if(anchor.id!=part.id)return null
    val i=if(part.text.startsWith(m.quote,m.offset))m.offset else part.text.indexOf(m.quote)
    return i until i+m.quote.length
}
fun shortCount(n:Int,width:Float):String{
    if(n.toString().length*7<=width||n<1000)return n.toString()
    val (d,suffix)=when{n>=100000000->100000000 to "억";n>=10000->10000 to "만";else->1000 to "천"}
    return (n/d).toString()+(if(n/d<10&&n%d>=d/10)"."+((n%d)/(d/10)) else "")+suffix
}

fun rediscoveryWeight(age:Long,since:Long?):Double {
    val a=age.coerceIn(0L,180L)/180.0
    val b=since?.coerceIn(0L,60L)?.div(60.0)?:1.0
    return a*a*b*b
}

fun pickPast(notes:List<Note>,now:Long,read:Map<String,*>,unit:Double):Note? {
    val weighted=notes.mapNotNull{n->
        if(n.deleted!=0L||n.until>now)return@mapNotNull null
        val elapsed=(read[n.id] as? Long)?.let{now-it}
        val weight=rediscoveryWeight(now-n.day.toEpochDay(),elapsed)
        if(weight>0.0)n to weight else null
    }
    var target=unit*weighted.sumOf{it.second}
    for((n,w) in weighted){if(target<w)return n;target-=w}
    return weighted.lastOrNull()?.first
}

fun linkedDraft(source:Note,quote:String,day:LocalDate=LocalDate.now()):Note{
    val prefix=if(quote.isBlank())"" else quote.lineSequence().joinToString("\n"){"> $it"}+"\n\n"
    return Note(day=day,parts=listOf(Part(text=prefix)),links=listOf(source.id))
}

fun previewText(body:String,query:String):String {
    val text=body.trim().replace(Regex("\\s+")," ")
    val pos=text.indexOf(query.trim().replace(Regex("\\s+")," "),ignoreCase=true)
    if(pos<=18)return text
    var start=pos-12
    if(text[start].isLowSurrogate())start--
    return "…"+text.drop(start)
}
