# Sestaveni a skutecny stav firmware

## Zdroje a toolchain

Oba adresare jsou exporty lokalnich projektu. `Solum_big_v0_1` je vetev
pro JD BWRY 480x800, `solum_tag_fw_v0` pro 360x184. Nazev `.slcp` uvnitr
big projektu zustal historicky `solum_tag_fw_v0.slcp`; cil v CMake je ale
`Solum_big_v0_1`. Prilozeny CMake obsahuje rucne doplnene aplikacni zdroje.
Pouha regenerace `.slcp` muze tyto zmeny prepsat; jako vstup pro tento postup
pouzivejte prilozeny `cmake_gcc`.

Instalujte od Silicon Labs **Simplicity SDK 2025.12.2**, podporu pro presny
BG22, ARM GCC, CMake >= 3.25 a Ninja. SDK ani jeho knihovny neukladame do Gitu.
V exportu SDK musi byt napr. `bluetooth_le_host`, `platform_core`, `devices`,
`bgapi_protocol` a odpovidajici binarni knihovny. SLC export muze obsahovat
jen potrebnou podmnozinu SDK; nelze libovolne nahradit slozku jinou verzi GSDK.

`-SdkPath` musi ukazovat na koren s temito balicky ve stejnem rozlozeni jako
SDK export projektu ze Simplicity Studio/SLC, nikoli na adresar instalatoru.
Pokud instalace drzi balicky oddelene, nejprve vytvorte kopirovany SDK export
Bluetooth SoC Empty pro tento MCU, presnou verzi SDK a zvoleny GCC toolchain.
Overte, ze export obsahuje soubory pozadovane v `solum_tag_fw_v0.cmake`.

PowerShell z korene repozitare, cesty nahradte svoji instalaci:

```powershell
powershell -File scripts/build.ps1 -Panel big -SdkPath C:\SDK\simplicity_sdk_2025.12.2 -ArmGccDir C:\Tools\arm-gnu-toolchain -CMake C:\Tools\CMake\bin\cmake.exe -Ninja C:\Tools\Ninja\ninja.exe
```

Pro maly panel pouzijte `-Panel small`. GCC cesta je koren obsahujici `bin`,
nikoli samotny soubor GCC. Vystup `.bin` je v `PROJEKT/cmake_gcc/build/base/`.
Build nepouziva cesty k uzivatelskemu uctu puvodniho autora ani nevyzaduje
`slt` na PATH. Vygenerovane soubory a copyright hlavicky zustavaji zachovane.

## Co je overene a co experimentalni

Big panel:

- Funkcni obraz a plny refresh byly fyzicky potvrzeny na JD 7.5" BWRY.
- Aktualni zdrojove `app.c` obsahuje GATT FW revision **0.3.9n**.
- Logical 480x800, physical scan 800x480, 2bpp a 96000 B.
- Barvy: 0 cerna, 1 bila, 2 zluta, 3 cervena.
- `BITMAP_BEGIN`: width/height u16 LE, data_len u32 LE, format 0x01 a 2 reserved bajty.
- `BITMAP_CHUNK`: offset u32 LE a nejvyse 76 B dat; 1264 chunku na obraz.
- BUSY ready=1, po refresh je nutne nechat dobehnout waveformu; drivejsi
  chybne cekani vedlo k sedemu/castecnemu obrazu.

Maly panel:

- Historicky funkcni nasazeny build byl 0.2.3 / Newton-Core 2.9.
- Lokalni zdrojovy projekt se dale menil; tento export nelze bez porovnani
  oznacit za bitove totozny s nasazenym dubnovym buildem.
- Exportovane male zdroje hlasi `0.2.4lp` (experimentalni low-power vetev).
- Sender v `hub_v0` pouziva 360x184 a jinou sirku bitmap delky/offsetu.
- Pred nasazenim na dalsi kus overit panel i realne vykresleni na testovaci desce.

## Baterie a NFC

Big zdroje 0.3.9n obsahuji BLE okna: po bootu 5 minut, po odpojeni 60 sekund,
potom cca 10 minut klid a 30 sekund reklamy. Intervaly jsou relativni k behu
FW, nikoli pevne hodiny typu 08:10. Pripojeni zastavuje casovac reklamniho okna.
Pri aktivnim prenosu se proto nezavre spojeni jen kvuli uplynuti 30 sekund.
Presny odber, vliv dalsich obvodu a dlouhodoba vydrz nebyly dolozeny merenim.

Experimentalni NFC cast cte PD0/PD2/PD3 kazdych 250 ms a pri detekci urovne
zkousi otevrit BLE na 60 sekund. Nejde o hotovy NFC prikazovy protokol.
Neni implementovano cteni prikazu z NFC pameti pres I2C a neni potvrzeno
spolehlive NFC probuzeni. Nelze na nej spolehat pro servis slozeneho stitku.
Pro prvni test pouzijte boot BLE okno po fyzickem power-cycle.

## BLE rozhrani

Skutecna service UUID: `b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4001`.
Command RX konci `4002`, Response TX `4003`, Display State `4004`.
Starsi navrh protokolu s `12345678...` neni implementovana UUID sada.

Request: cmd u8, seq u8, delka payloadu u16 LE, payload.
Response: cmd u8, seq u8, status u8, delka u16 LE, payload.
GET_INFO (0x02) poskytuje mj. verzi a battery_mv; u big bateriove diagnostiky
se hodnota meri na pozadani. Jednotlive stare buildy nemusi mit stejne mereni.

## Co tento export zatim nepotvrzuje

Pri priprave verejneho exportu dne 2026-12-23 byly oba projekty uspesne
sestaveny ARM GCC 12.2.1 s mistnim SDK exportem 2025.12.2. Big binarni vystup
mel 186624 B, maly 184044 B. Proslo take 8 izolovanych testu Python skriptu
(bez pripojeni k hardwaru) a syntakticka kontrola PowerShell skriptu.

Testy lze zopakovat bez sondy a bez SDK:

```powershell
.\.venv\Scripts\python.exe -m unittest discover -s tests -v
```

Novy build overujeme na mistnim toolchainu s existujicim SDK exportem.
Neni to test ciste instalace SDK na jinem PC ani novy hardwarovy test
destruktivniho mazani. Zadne zarizeni nebylo pri priprave GitHubu smazano ani
flashnuto. Ke kazdemu dalsimu kusu ulozte presny typ panelu, verzi a vysledek
fyzickeho testu; neprebirejte status stareho kusu automaticky.
