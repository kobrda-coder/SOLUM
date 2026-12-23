# Nahravani obrazku z PC a Androidu

Tento postup zacina **az po nahrani naseho FW** do kompatibilniho stitku.
Originalni SOLUM FW nepouziva nase BLE prikazy. Pro prvni instalaci FW je
potreba sonda; pro kazde dalsi nahrani obrazku uz staci Bluetooth LE.

| Klient | Maly 360x184 | Big 480x800 | Co pouzit |
| --- | --- | --- | --- |
| PC Python | ano, `hub_v0` | ano, `send_big_panel_image.py` | Otestovane prenosy z PC; doporucena cesta pro big a presnou rotaci. |
| Android | ano | ano | SOLUM Label Studio, vzdy overit profil panelu. |
| Windows WPF | ano | ano | SOLUM Label Studio, zdroje a navod na sestaveni nize. |

## PC: nejprve pripojeni

Na Windows zapnete Bluetooth, pripojte BLE adapter (pouzivali jsme ASUS USB-BT400)
a v koreni repozitare pripravte `.venv` podle hlavniho navodu. USB sonda nemusi
byt pripojena. Zavrete aplikaci v telefonu, pokud si drzi spojeni se stitkem.

```powershell
.\.venv\Scripts\python.exe scan_ble_adverts.py --timeout 15 --contains SOLUM
```

Do dalsich prikazu vlozte **vlastni** BLE adresu. Jmeno se odvozuje od identity
MCU; neposilejte obraz na nahodne prvni zarizeni v seznamu.
Pokud big stitek spi, po resetu je 5 minut viditelny, jinak je treba pockat na
jeho pravidelne BLE okno. Dlouhy scan senderu konci okamzite, kdyz cil najde.

Pro info vcetne `battery_mv` (pokud je podporovano dana verzi):

```powershell
.\.venv\Scripts\python.exe hub_v0/solum_hub_v0.py --response-timeout 30 info --device AA:BB:CC:DD:EE:FF
```

## PC: big obraz, orientace a pozadi

Vstupem muze byt PNG/JPG. Big sender sklada obsah do landscape plochy
**800x480**, interne provadi prevod na panelovy scan a big 32bit protokol.

```powershell
.\.venv\Scripts\python.exe send_big_panel_image.py obraz.png --device AA:BB:CC:DD:EE:FF --scan-timeout 660 --response-timeout 240 --fit contain
```

`--fit contain` zachova cely obraz a doplni okraje. `--fit cover` vyplni panel
a muze oriznout kraje. `--rotate 90` otaci zdroj proti smeru hodinovych rucicek,
`--rotate 270` po smeru. Pokud chcete presne logo bez orezani, pouzijte contain.

Logo s pruhlednym PNG na cernem pozadi:

```powershell
.\.venv\Scripts\python.exe send_big_panel_image.py logo.png --device AA:BB:CC:DD:EE:FF --scan-timeout 660 --response-timeout 240 --background black --fit contain --preview preview_cards/logo_black.png
```

Skript neprebarvuje samotne logo na bilou: pruhlednost slozi na vybrane pozadi
a barvy prevedou do BWRY palety. Bile logo se zlutymi doplnky si pripravte uz
ve vstupnim PNG. Nahled se uklada do `preview_cards/`, tyto osobni obrazky se
nesynchronizuji do repozitare. V nahledu predem zkontrolujte i ceske znaky.

Big bitmapa ma **96000 B**, 2 bity na pixel a 1264 chunku. Prenos muze trvat
nekolik minut, pote nechte dobehnout refresh. `display_state=6` potvrzuje stav
protokolu; zmenu obrazu je nutne zkontrolovat primo na displeji.

## PC: maly panel

Pripravte obraz **360x184** a pouzijte maly sender:

```powershell
.\.venv\Scripts\python.exe hub_v0/solum_hub_v0.py --scan-timeout 15 --response-timeout 60 set-bitmap --device AA:BB:CC:DD:EE:FF --image maly_obraz.png
```

Packed obraz ma 16560 B. Pro maly panel nepouzivejte big sender ani big bitmapovy
protokol. V nasem zdrojovem exportu je maly FW experimentalni `0.2.4lp`.

## Android: instalace a pouziti

Sestavene testovaci APK je v [downloads/SolumLabelStudio-debug.apk](../downloads/SolumLabelStudio-debug.apk).
Jde o debug aplikaci pro Android **8.0+**, nikoli o instalaci z Google Play.
Stahnete APK do vlastniho telefonu a instalaci povolte pro pouzity zdroj.
Pokud telefon hlasi konflikt podpisu, muze uz obsahovat build podepsany jinym
vyvojovym klicem. Odinstalace stare aplikace smaze jeji ulozene navrhy a nastaveni;
pred takovym krokem je nejdriv zachovejte. Neni treba odinstalovavat, pokud
se aktualizace normalne nabidne.

1. Zapnete Bluetooth a otevrite **SOLUM Label Studio**.
2. Povolte opravneni pro vyhledavani/pripojovani okolnich zarizeni. Starsi Android
   muze pro BLE scan potrebovat take polohu a zapnutou systemovou sluzbu polohy.
3. Pouzijte **Scan** a klepnete na kartu sveho stitku.
4. Pres **Panel** zvolte `Small 360x184` nebo **`Big 480x800`**. Nespolehejte jen
   na automaticke rozpoznani nazvu; profil se uklada k BLE adrese.
5. Pres **Info** zkontrolujte komunikaci a verzi FW.
6. Otevrite editor klepnutim na kartu/nahled; pres **Vlozit > Obrazek** vyberte
   soubor z telefonu. Pripadne pouzijte text a dalsi prvky editoru.
7. V nahledu upravte meritko, polohu a orientaci, potom **Odeslat**.
8. Nechte aplikaci v popredi do dokonceni prenosu a overte realny refresh panelu.

Big editor pracuje s logickym platnem **480x800**. Pokud pripraveny obraz
v landscape vypada otoceny, upravte jej pred importem podle nahledu, pripadne
pouzijte PC sender s explicitnim `--rotate`. Zachovani spravne orientace je
dulezitejsi nez automaticke vyplneni plochy orezem.

Verejne APK obsahuje upravu proti lokalnimu experimentu: **automaticky NFC reader
je vypnuty**, aby pri pouhem prilozeni neprovadel testovaci zapisy do NFC pameti.
Tlacitko NFC test pouze vypise tuto informaci. NFC WAKE neni hotova funkce FW.
Novy build byl sestaven, ale v ramci pripravy GitHubu nebyl znovu instalovan
na telefon a nebyl proveden novy fyzicky BLE upload.

## Android: sestaveni ze zdroju

Otevrete slozku `android_aplikace` v Android Studiu. Pouzijte lokalni Android SDK
s API 36 a JDK dodane s Android Studiem. `local.properties` s vasimi cestami
nepatri do Gitu. Studio jej vytvori lokalne; prikazovy radek umi `ANDROID_HOME`.

```powershell
cd android_aplikace
# Nastavte vlastni cesty, pokud je nemate v prostredi:
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat --no-daemon assembleDebug
```

Vystup je `app/build/outputs/apk/debug/app-debug.apk`. Gradle wrapper a verze
pluginu jsou v projektu; soukromy podpisovy klic se nesiri.
Pri teto publikaci proslo `assembleDebug` se stavajicim Gradle 9.0.0,
AGP 8.7.3 a Kotlin 2.0.21; nevydavame to za doporucenou kombinaci nejnovejsich nastroju.
APK v `downloads` je kopie vystupu popsaneho buildu; jeho SHA-256 je v
`downloads/SHA256SUMS.txt`.

## Windows: graficka PC aplikace

Zdrojovy projekt je v `pc_aplikace/SolumLabelStudio.sln`, pro Windows 10/11 s BLE.
Historicky cili na **.NET 7 WPF**. Lokalni sestaveni bylo overeno SDK 7.0.203;
nejde o migraci na aktualni .NET a tato starsi runtime vetev uz nema podporu.
Pro bezne odeslani bez teto zavislosti lze pouzit Python postup vyse.

Sestaveny [Windows ZIP](../downloads/SolumLabelStudio-windows.zip) lze rozbalit
a spustit souborem `SolumLabelStudio.exe`, pokud je .NET 7 Desktop Runtime
uz nainstalovany. Balicek je framework-dependent, runtime v nem neni.
Build byl overen, ale novy GUI/BLE test proti fyzickemu stitku pri teto priprave neprobehl.

Na pocitaci s odpovidajicim SDK/Desktop Runtime:

```powershell
dotnet build pc_aplikace/SolumLabelStudio.sln -c Release
dotnet run --project pc_aplikace/SolumLabelStudio/SolumLabelStudio.csproj -c Release
```

V aplikaci:

1. **Vyhledat stitky**, potom vyberte sve zarizeni.
2. V poli **Panel** nastavte spravny profil. Big ma delku 96000 B.
3. **Info** overi pripojeni.
4. **Vybrat obrazek**, zkontrolovat nahled a **Odeslat do stitku**.
5. Pockat na plny fyzicky refresh.

WPF loader obraz natahuje do logickeho rozmeru profilu a nema stejny contain/cover
prepinac jako Python. Pro big mu pripravte vstup rovnou 480x800, pro maly 360x184,
a pruhlednost slucte na chtene pozadi jeste pred importem. Presnou kompozici
800x480 s pruhlednym logem pohodlneji obslouzi PC Python sender.

Servisni tlacitko pro BLE cache neni soucast bezneho nahravani: vyzaduje prava
administratora, zalohuje a maze Windows cache zvoleneho zarizeni. Pri prvnim
problemu nejdriv overte baterii, spravny profil a to, ze neni pripojen jiny klient.
