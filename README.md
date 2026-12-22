# 하루 0.1
Android 9 이상, 최신 Android System WebView 권장. 인터넷 권한 없음.
웹 시안은 assets/Haru.html을 Chrome에서 연다. 앱과 별도 저장된다.
설정에서 먼저 비밀번호를 지정한다. 백업 비밀번호는 별도이며 복구 수단이 없다.
복원은 동일한 기록을 제외하고 추가한다. 수정된 기록은 두 버전 모두 남을 수 있다.
사진은 일기마다 한 장, 긴 변 1600px 이하 JPEG로 저장한다.
초기 버전은 전체 기록을 한 번에 저장하므로 대용량 사진 기록에는 적합하지 않다.
파일 선택 중에는 자동 잠금을 일시 중단한다. 앱을 삭제하기 전에 백업한다.

## 빌드
Linux, JDK 21, Android SDK platform 35 및 build-tools 36.0.0, zip 필요.
ANDROID_HOME 지정 후 bash build.sh 실행. 개인 테스트용 디버그 서명.
기존 앱 위에 설치하려면 같은 debug.jks가 필요하다. 서명 키는 소스에 포함하지 않는다.
