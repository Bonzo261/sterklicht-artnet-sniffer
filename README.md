# Sterklicht Art-Net Sniffer

Android-app om te controleren of [Sterklicht](https://github.com/Bonzo261/sterklicht)
Art-Net uitstuurt. De telefoon luistert op het wifi-netwerk naar ArtDmx-pakketten
(UDP-poort 6454) en laat zien wat er binnenkomt, in dezelfde stijl als de
lichttafel.

## Wat je ziet

- **Komt het aan?** Groot in beeld: *Ontvangt Art-Net*, *Signaal weg* of *Wacht op
  signaal…*, met het IP-adres van de afzender.
- **Pakketten per seconde, ontvangen en gemist.** Sterklicht stuurt 44 pakketten per
  seconde per universe. De app controleert de volgnummers en telt gemiste pakketten
  en pakketten in de verkeerde volgorde.
- **Uitvoer per kanaal.** Alle 512 kanalen van de gekozen universe, net als het
  tabblad *Uitvoer* in Sterklicht, in % of 0–255. Een kanaal dat net veranderde,
  krijgt een gele rand; tik een kanaal aan voor details.
- **Waarschuwingen**, bijvoorbeeld als twee bronnen naar dezelfde universe sturen of
  als er veel minder dan 44 pakketten per seconde binnenkomen.
- **Vastzetten** bevriest het raster, zodat je rustig kunt kijken.

Universes zijn genummerd zoals in Sterklicht: universe 1 = Art-Net 0:0:0.

## Installeren

Bij elke wijziging bouwt GitHub de app. Download `sterklicht-artnet-sniffer.apk` bij
de nieuwste **Release** (rechts op de repo-pagina) en open die op je telefoon. Sta
installeren uit onbekende bron toe als Android daarom vraagt. Nieuwe versies
installeren over de oude heen.

## Signaal krijgen

1. Zet telefoon en Sterklicht-computer op hetzelfde netwerk.
2. In Sterklicht: **Beheer › Netwerk instellen…**, vink **Art-Net** aan en kies de
   netwerkkaart van dat netwerk.
3. Komt er niets binnen? Kies **Naar één node** en vul het IP-adres in dat de app
   onderaan laat zien. Veel wifi-routers laten broadcast slecht door.
4. Zitten je nodes op een 2.x.x.x-netwerk, dan ziet de telefoon dat alleen als hij
   ook in dat netwerk zit.

De app luistert alleen als hij op de voorgrond staat, en houdt het scherm aan.

## Bouwen

`./gradlew assembleRelease` (JDK 17, Android SDK 35). De tests van het Art-Net-deel
draaien met `./gradlew testDebugUnitTest`.

De sleutel `app/sterklicht-sniffer.keystore` staat bewust in de repo, zodat elke
build dezelfde handtekening heeft. Hij is alleen voor deze testapp.
