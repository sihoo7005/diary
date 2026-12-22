package local.haru.book

import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONObject
import java.io.OutputStream

data class Export(val entries:List<Note>,val format:String,val pictures:Boolean)
fun Book.writeFile(uri:Uri,export:Export){
    val notes=export.entries
    val ids=notes.map{it.id}.toSet()
    require(notes.isNotEmpty())
    requireNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).use{out->
        if(export.format=="pdf")writePdf(out,export)
        else out.bufferedWriter().use{writer->
            if(export.format=="md"){
                val index=notes.mapIndexed{i,n->n.id to i+1}.toMap()
                notes.forEachIndexed{i,n->
                    writer.appendLine("<a id=\"entry-${i+1}\"></a>")
                    writer.appendLine("# ${n.day}  ${n.title}\n")
                    for(p in n.parts){
                        if(p.pic.isEmpty())writer.appendLine(p.text)
                        else if(export.pictures)writer.appendLine("\n![사진](data:image/jpeg;base64,${photo(p.pic).b64()})\n")
                    }
                    for(id in n.links)index[id]?.let{k->writer.appendLine("\n[연결 · ${notes[k-1].day} · 기록 $k](#entry-$k)")}
                    writer.appendLine("\n---\n")
                }
            }else{
                writer.append("[")
                notes.forEachIndexed{i,n->
                    if(i>0)writer.append(",")
                    val copy=n.copy(links=n.links.filter{it in ids},parts=n.parts.filter{export.pictures||it.pic.isEmpty()})
                    val obj=copy.json().apply{remove("time");remove("deleted")}
                    val parts=obj.getJSONArray("parts")
                    copy.parts.forEachIndexed{j,p->if(p.pic.isNotEmpty())parts.getJSONObject(j).put("jpegBase64",photo(p.pic).b64())}
                    writer.append(obj.toString())
                }
                writer.append("]")
            }
        }
    }
}
private fun Book.writePdf(out:OutputStream,export:Export){
    val doc=PdfDocument()
    var page:PdfDocument.Page?=null
    var number=0
    var y=44
    fun next(){
        page?.let{doc.finishPage(it)}
        page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,++number).create())
        y=44
        page!!.canvas.drawText("하루     /     $number",44f,818f,Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=10f;color=Color.GRAY})
    }
    fun paragraph(text:String,size:Float,bold:Boolean=false){
        val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{
            textSize=size;isFakeBoldText=bold;color=if(bold)Color.rgb(30,90,76) else Color.DKGRAY
        }
        val lines=StaticLayout.Builder.obtain(text,0,text.length,paint,507).setLineSpacing(3f,1.15f).build()
        var start=0
        while(start<lines.lineCount){
            val top=lines.getLineTop(start)
            if(y+lines.getLineBottom(start)-top>790)next()
            var end=start
            while(end+1<lines.lineCount&&y+lines.getLineBottom(end+1)-top<=790)end++
            val h=lines.getLineBottom(end)-top
            with(page!!.canvas){save();clipRect(44,y,551,y+h);translate(44f,(y-top).toFloat());lines.draw(this);restore()}
            y+=h;start=end+1
        }
        y+=9
    }
    try{
        val index=export.entries.mapIndexed{i,n->n.id to i+1}.toMap()
        export.entries.forEachIndexed{i,n->
            next();paragraph("${n.day}   ·   기록 ${i+1}",12f,true)
            if(n.title.isNotBlank())paragraph(n.title,20f,true)
            for(p in n.parts){
                if(p.pic.isEmpty()){if(p.text.isNotEmpty())paragraph(p.text,13f)}
                else if(export.pictures){
                    val bmp=requireNotNull(bitmap(p.pic))
                    val ratio=minOf(507f*p.width/100/bmp.width,700f/bmp.height)
                    val w=(bmp.width*ratio).toInt().coerceAtLeast(1);val h=(bmp.height*ratio).toInt().coerceAtLeast(1)
                    if(y+h>790)next()
                    val left=(595-w)/2
                    page!!.canvas.drawBitmap(bmp,null,Rect(left,y,left+w,y+h),Paint(Paint.FILTER_BITMAP_FLAG))
                    y+=h+12
                }
            }
            n.links.mapNotNull{index[it]}.forEach{k->paragraph("연결 · 기록 $k",11f,true)}
        }
        doc.finishPage(page!!);page=null;doc.writeTo(out)
    }finally{page?.let{doc.finishPage(it)};doc.close()}
}
