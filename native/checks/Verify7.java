import local.haru.book.*;
import java.time.LocalDate;
import java.util.*;
class Verify7 {
    static final LocalDate day = LocalDate.of(2026,12,23);
    static final long now = day.toEpochDay();
    static Note note(String id, int age, long deleted, long until) {
        return new Note(id, day.minusDays(age), "12:00", id, List.of(new Part("본문","","p",100)),deleted,List.of(),until,List.of());
    }
    public static void main(String[] args) {
        assert FeaturesKt.rediscoveryWeight(90,30L)==0.0625;
        assert FeaturesKt.rediscoveryWeight(180,null)==1;
        assert FeaturesKt.rediscoveryWeight(300,60L)==1;
        assert FeaturesKt.rediscoveryWeight(300,0L)==0;
        var a=note("a",90,0,0);
        var b=note("b",180,0,now);
        var pool=List.of(note("today",0,0,0),note("future",-1,0,0),note("trash",200,1,0),note("seal",201,0,now+1),a,b);
        assert FeaturesKt.pickPast(pool,now,Map.of(),0.199)==a;
        assert FeaturesKt.pickPast(pool,now,Map.of(),0.201)==b;
        assert FeaturesKt.pickPast(pool,now,Map.of("b",now),0.99)==a;
        assert FeaturesKt.pickPast(pool,now,Map.of("a",now,"b",now),0.0)==null;
        var draft=FeaturesKt.linkedDraft(a,"첫 줄\n둘째 줄",day);
        assert draft.getBody().equals("> 첫 줄\n> 둘째 줄\n\n");
        assert draft.getDay().equals(day)&&draft.getLinks().equals(List.of("a"));
        assert !draft.getId().equals(a.getId());
        assert FeaturesKt.linkedDraft(a,"",day).getBody().isEmpty();
        assert FeaturesKt.previewText("가".repeat(300)+"검색어","검색어").indexOf("검색어")==13;
        System.out.println("PASS weights, exclusions, links, quotes, search previews");
    }
}
