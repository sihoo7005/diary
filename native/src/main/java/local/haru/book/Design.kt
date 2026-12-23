package local.haru.book

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight

enum class Mark(val label:String,val data:String){
    Dice("무작위 과거 기록","M6 3H18Q21 3 21 6V18Q21 21 18 21H6Q3 21 3 18V6Q3 3 6 3Z M7 7H7.3M16.7 7H17M12 12H12.3M7 17H7.3M16.7 17H17"),
    Photo("사진 추가","M5 3H19Q21 3 21 5V19Q21 21 19 21H5Q3 21 3 19V5Q3 3 5 3Z M3 17L8 12L12 16L16 11L21 16 M15 7A1.3 1.3 0 1 1 12.4 7A1.3 1.3 0 1 1 15 7"),
    Link("기록 연결","M9 7H7A5 5 0 0 0 7 17H9 M15 7H17A5 5 0 0 1 17 17H15 M8 12H16"),
    Tag("태그 삽입","M10 3L6 21M18 3L14 21M4 8H21M3 16H20"),
    Undo("실행 취소","M8 5L3 10L8 15M3 10H14Q21 10 21 18"),
    Redo("다시 실행","M16 5L21 10L16 15M21 10H10Q3 10 3 18"),
    History("수정 이력","M3 5V10H8M3 10A9 9 0 1 1 5 18M12 7V12L15 14"),
    Check("완료","M4 12L9 17L20 6"),
    Calendar("달력","M5 5H19Q21 5 21 7V19Q21 21 19 21H5Q3 21 3 19V7Q3 5 5 5Z M7 3V7M17 3V7M3 10H21 M8 15H10"),
    ListView("타임라인","M4 5H5M4 12H5M4 19H5M9 5H21M9 12H21M9 19H21"),
    Up("달력 접기","M6 15L12 9L18 15"),
    Down("달력 펼치기","M6 9L12 15L18 9"),
    Left("이전","M15 6L9 12L15 18"),
    Right("다음","M9 6L15 12L9 18"),
    Back("돌아가기","M10 5L3 12L10 19M3 12H21"),
    Trash("휴지통으로 이동","M3 6H21M9 6V3H15V6M6 6L7 21H17L18 6M10 10V17M14 10V17"),
    Lock("봉인 해제일 선택","M5 10H19V21H5ZM8 10V7A4 4 0 0 1 16 7V10M12 14V17"),
    Home("홈","M3 10L12 3L21 10V20H15V14H9V20H3Z"),
    Chart("통계","M4 19V11M12 19V4M20 19V8"),
    Plus("새 일기","M4 12H20M12 4V20"),
    Search("검색","M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21"),
    Settings("설정","M3 7H7M11 7H21M3 17H13M17 17H21M7 4H11V10H7ZM13 14H17V20H13Z"),
    Display("화면","M19 12A7 7 0 1 1 5 12A7 7 0 1 1 19 12 M12 1V2M12 22V23M1 12H2M22 12H23M4 4L5 5M19 19L20 20M4 20L5 19M19 5L20 4"),
    Pen("작성","M4 16L17 3L21 7L8 20L3 21ZM14 6L18 10"),
    Bell("알림","M5 11Q5 4 12 4Q19 4 19 11V14L21 17H3L5 14ZM10 20Q12 23 14 20M12 2V4"),
    Cloud("Google Drive","M7 18H5A4 4 0 0 1 5 10A7 7 0 0 1 18.8 10A4 4 0 0 1 19 18H17M12 21V11M9 14L12 11L15 14"),
    Folder("데이터 관리","M3 5H10L12 8H21V19H3ZM3 11H21"),
    Info("앱 정보","M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M12 11V16M12 7V7.4")
}

@Composable fun Glyph(mark:Mark,color:Color=MaterialTheme.colorScheme.onSurfaceVariant,side:Int=22){
    val path=remember(mark){PathParser().parsePathString(mark.data).toPath()}
    Canvas(Modifier.size(side.dp)){
        scale(size.minDimension/24f,pivot=androidx.compose.ui.geometry.Offset.Zero){
            drawPath(path,color,style=Stroke(1.85f,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Tool(mark:Mark,enabled:Boolean=true,selected:Boolean=false,label:String=mark.label,click:()->Unit){
    val c=MaterialTheme.colorScheme
    TooltipBox(positionProvider=TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip={PlainTooltip{Text(label)}},state=rememberTooltipState()){
        IconButton(onClick=click,enabled=enabled,modifier=Modifier.size(48.dp).semantics{contentDescription=label}){
            Glyph(mark,when{!enabled->c.onSurface.copy(.25f);selected->c.primary;else->c.onSurfaceVariant})
        }
    }
}
@Composable fun SettingLine(title:String,mark:Mark,detail:String="",enabled:Boolean=true,onTap:()->Unit){
    val c=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(enabled=enabled,onClick=onTap).padding(horizontal=15.dp,vertical=15.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
        Glyph(mark)
        Column(Modifier.weight(1f)){
            Text(title,fontWeight=FontWeight.Medium,fontSize=16.sp)
            if(detail.isNotBlank())Text(detail,color=c.onSurfaceVariant,fontSize=13.sp,lineHeight=19.sp,modifier=Modifier.padding(top=3.dp))
        }
        Glyph(Mark.Right,c.onSurfaceVariant.copy(.55f),17)
    }
}
