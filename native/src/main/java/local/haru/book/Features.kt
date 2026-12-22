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
