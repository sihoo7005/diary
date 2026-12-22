import local.haru.book.*;
import java.time.LocalDate;
import java.util.*;
class Verify4 {
 static Note note(String id,int day,long removed,String... links){
    return new Note(id,LocalDate.of(2026,12,day),"12:00",id,List.of(new Part("기록","",id,100)),removed,List.of(links));
 }
 public static void main(String[] args){
    var a=note("a",20,0,"b","removed");
    var b=note("b",21,0);
    var c=note("c",19,0,"a");
    var all=List.of(a,b,c,note("removed",15,1),note("other",10,0));
    assert FeaturesKt.related(a,all).equals(List.of(c,b));
    assert FeaturesKt.related(b,all).equals(List.of(a));
    assert BookKt.readNote(a.json()).equals(a);
    var old=a.json();old.remove("links");
    assert BookKt.readNote(old).getLinks().isEmpty();
    assert FeaturesKt.addPoint("0",8).equals("048");
    assert FeaturesKt.addPoint("2",0).equals("210");
    assert FeaturesKt.addPoint("1",7).equals("147");
    assert FeaturesKt.addPoint("140",8).equals("1408");
    assert FeaturesKt.addPoint("056",0).equals("056");
    System.out.println("PASS links, backlinks, sorting, trash exclusion, legacy reads, pattern rules");
 }
}
