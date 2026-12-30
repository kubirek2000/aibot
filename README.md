# AI Bot (Fabric, Minecraft 1.21.11)

## Budowanie
Wymagany JDK 21 lub nowszy (Gradle 9 działa na 17+, mod kompiluje się do 21).

    ./gradlew build          # Windows: gradlew.bat build

Wynik: `build/libs/aibot-1.0.0.jar` (nie ten z dopiskiem -sources).
Wrzuć go do `.minecraft/mods/` razem z Fabric API 1.21.11.

## Komendy (na czacie, nie są wysyłane na serwer)
    ./aion  ./aioff  ./aistatus
    ./aipulapki on|off (pajęczyny i lawa, domyślnie wyłączone)
    ./ailuk on|off    (łuk i kusza, domyślnie wyłączone)
    ./aipvp on|off    (walka z graczami ze wszystkimi dodatkami: pajęczyny, lawa, łuk, maczuga, włócznia)
    ./aiprogress on|off  (sam zdobywa sprzęt; po śmierci wraca po rzeczy. Netheru i smoka jeszcze nie ma)
    Naprawa: poniżej 35% zbroi (z Mending) bot odskakuje i naprawia się butelkami XP do 75%.
    Obrona: gdy przeciwnik jest wyżej po wind charge lub perle, tarcza albo ucieczka.
    Z mieczem w ręce bot nie używa wind charge ani pereł.
    ./aibron auto|mace|spear (maczuga skacze z wind charge, włócznia pcha i szarżuje)
    ./aiauto on|off   (sam włącza walkę w meczu, usypia w lobby)
    ./aitarget mobs|players|all|none
    ./aifollow <nick>|off
    ./aitrust add|remove <nick>
    ./aigoal stoj | eksploruj | idz <x> <y> <z> | kop <blok> [ile]

## Uwagi
- F3+P wyłącza pauzę po utracie fokusu okna (singleplayer).
- Większość publicznych serwerów zabrania botów. Używaj na własnym świecie lub za zgodą administracji.
