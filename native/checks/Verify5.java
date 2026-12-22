import local.haru.book.*;
import java.time.LocalDate;
import java.util.List;
class Verify5 {
 public static void main(String[] args){
    var today=LocalDate.now();
    var part=new Part("가나다 abc 가나다","","p",100);
    var memo=new Memo("가나다","메모",8,"p","m");
    var n=new Note("n",today,"18:00","제목",List.of(part),0,List.of("a"),today.plusDays(1).toEpochDay(),List.of(memo));
    assert n.sealedNow();
    assert BookKt.readNote(n.json()).equals(n);
    var old=n.json(); old.remove("until");old.remove("memos");
    assert !BookKt.readNote(old).sealedNow()&&BookKt.readNote(old).getMemos().isEmpty();
    assert FeaturesKt.memoRange(memo,part,n.getParts()).getFirst()==8;
    assert FeaturesKt.shortCount(78,25f).equals("78");
    assert FeaturesKt.shortCount(12345,24f).equals("1.2만");
    System.out.println("PASS old data, memo anchor, sealed record serialization, chart labels");
 }
}
