import local.haru.book.*;
import java.time.LocalDate;
import java.util.*;
import org.json.JSONObject;
class Verify3 {
 public static void main(String[] args)throws Exception{
  var day=LocalDate.of(2026,12,22);
  var a=new Part("앞","","a",100);var b=new Part("뒤","","b",100);
  var pic=new Part("","photo","c",50);
  var n=new Note("a",day,"08:30","#일기 #생각정리",List.of(a,pic,b),0,List.of());
  var m=new Note("b",day,"12:00","#생각정리",List.of(new Part("가😀","","t",100)),0,List.of());
  assert FeaturesKt.rankTags(List.of(n,m)).get(0).getFirst().equals("생각정리");
  assert FeaturesKt.tagAt("아침 #생",5).equals("생");
  assert FeaturesKt.tagAt("아침 #생 ",6)==null;
  assert FeaturesKt.tagAt("#",1).equals("");
  assert FeaturesKt.counts(List.of(n,m)).get(day)==4;
  assert FeaturesKt.density(null)==0f;
  assert FeaturesKt.density(99)<FeaturesKt.density(100);
  assert FeaturesKt.density(299)<FeaturesKt.density(300);
  assert FeaturesKt.density(699)<FeaturesKt.density(700);
  assert FeaturesKt.mergeBlocks(List.of(a,b)).get(0).getText().equals("앞뒤");
  assert BookKt.readNote(n.json()).equals(n);
  var legacy=n.json();
  for(int i=0;i<3;i++)legacy.getJSONArray("parts").getJSONObject(i).remove("width");
  assert BookKt.readNote(legacy).getParts().get(1).getWidth()==100;
  System.out.println("PASS tag rank/filter, density, counts, merge, photo size, v0.2 compatibility");
 }
}
