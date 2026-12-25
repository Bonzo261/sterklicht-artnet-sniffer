# Sterklicht Art-Net Sniffer

Nederlands · [English](README.en.md)

_Controleert Art-Net én sACN._

Android-app om te controleren of [Sterklicht](https://github.com/Bonzo261/sterklicht)
DMX uitstuurt via Art-Net en sACN. De telefoon luistert op het wifi-netwerk naar
Art-Net (UDP-poort 6454) en sACN/E1.31 (UDP-poort 5568, multicast en unicast) en
laat zien wat er binnenkomt, in dezelfde stijl als de lichttafel.

De app volgt de taal van je telefoon: Nederlands als die op Nederlands staat, anders
Engels. De teksten staan in `app/src/main/res/values-nl` en `app/src/main/res/values`.

## Wat je ziet

- **Komt het aan?** Groot in beeld: *Ontvangt Art-Net + sACN*, *Signaal weg* of
  *Wacht op signaal…*. Per protocol zie je de afzender en het aantal universes.
- **Pakketten per seconde, ontvangen en gemist.** Sterklicht stuurt 44 pakketten per
  seconde per universe. De app controleert de volgnummers en telt gemiste pakketten
  en pakketten in de verkeerde volgorde (voor sACN volgens de regels van E1.31).
- **Uitvoer per kanaal.** Kies een stroom (bijv. *Art-Net 1* of *sACN 1*) en zie alle
  512 kanalen, net als het
  tabblad *Uitvoer* in Sterklicht, in % of 0–255. Een kanaal dat net veranderde,
  krijgt een gele rand; tik een kanaal aan voor details.
- **Waarschuwingen**, bijvoorbeeld als twee bronnen naar dezelfde universe sturen of
  als er veel minder dan 44 pakketten per seconde binnenkomen. Bij sACN zie je ook de
  bronnaam en prioriteit, en of Sterklicht de stroom netjes heeft beëindigd.
- **Vastzetten** bevriest het raster, zodat je rustig kunt kijken.

Universes zijn genummerd zoals in Sterklicht: universe 1 = Art-Net 0:0:0 = sACN 1
(multicast 239.255.0.1). Voor sACN via multicast meldt de app zich aan voor universe
1 t/m 16; via unicast komt elke universe binnen.

## Installeren

Bij elke wijziging bouwt GitHub de app. Download `sterklicht-artnet-sniffer.apk` bij
de nieuwste **Release** (rechts op de repo-pagina) en open die op je telefoon. Sta
installeren uit onbekende bron toe als Android daarom vraagt. Nieuwe versies
installeren over de oude heen.

## Signaal krijgen

1. Zet telefoon en Sterklicht-computer op hetzelfde netwerk.
2. In Sterklicht: **Beheer › Netwerk › Uitgangen instellen…**, kies de netwerkkaart van dat
   netwerk en vink **Art-Net** en/of **sACN** aan.
3. Komt er niets binnen? Kies **Naar één node** en vul het IP-adres in dat de app
   onderaan laat zien. Veel wifi-routers laten broadcast en multicast slecht door.
4. Zitten je nodes op een 2.x.x.x-netwerk, dan ziet de telefoon dat alleen als hij
   ook in dat netwerk zit.

De app luistert alleen als hij op de voorgrond staat, en houdt het scherm aan.

## Bouwen

`./gradlew assembleRelease` (JDK 17, Android SDK 35). De tests van het Art-Net- en sACN-deel
draaien met `./gradlew testDebugUnitTest`.

De sleutel `app/sterklicht-sniffer.keystore` staat bewust in de repo, zodat elke
build dezelfde handtekening heeft. Hij is alleen voor deze testapp.

## Licentie

De sniffer hoort bij Sterklicht en heeft dezelfde licentie: vrije software onder de [GNU General Public License versie 3](LICENSE) (of later). Je mag hem gebruiken, delen en aanpassen; wie een aangepaste versie verspreidt, moet die ook onder de GPL en met broncode delen.
