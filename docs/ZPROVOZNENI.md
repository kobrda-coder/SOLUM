# Od originalniho stitku k nasemu firmware

## 1. Identifikace a priprava

Overte oznaceni MCU EFR32BG22C224F512GM32, typ panelu a revizi PCB.
Vyfotte si desku, bateriove kontakty, polaritu a oznaceni servisnich plosek.
Tento navod neuvadi univerzalni souradnice plosek: mezi deskami se lisi a v
podkladech neni jednoznacna fotografie vsech revizi. Ridte se signaly na PCB
a merenim; neodvozujte zapojeni jen z polohy nebo barvy dratu.

Pred smazanim si poznacte typ stitku. Je-li userdata profil pristupny, ulozte
jeho textovy vypis. U zamceneho kusu obvykle normalni cteni flash nefunguje.
Standardni Device Erase neni zaloha originalniho FW a neumozni jeho obnoveni.

## 2. Napajeni: baterie je samostatna od sondy

V nasem pracovnim zapojeni byly **vodice napajeny pajkou na bateriove kontakty
stitku** a pripojena baterie byla izolovana izolepou, aby se nemohla dotknout
PCB ani ostatnich kontaktu. Slo o elektricke pripojeni puvodniho napajeni,
nikoli o napajeni ze SWD sondy. Izolujte vodice a odkryte spoje a zajistete je
proti vytrzeni. Na samotny clanek nepajet; pouzijte jeho drzak/kontakty.

Pouzijte puvodni zapojeni baterii daneho modelu. Pocet clanku sam o sobe neurcuje
napeti (mohou byt paralelne). Multimetrem overte polaritu a napeti mezi BAT+
a BAT- primo na PCB. U nas se pracovalo s napajenim okolo **3 V**.
Pri pouziti laboratorniho zdroje odpojte baterii a nastavte napeti odpovidajici
puvodnimu napajeni; sledujte pripadny pokles pri refreshi displeje.

**Neprivadejte 5 V z USB na BAT+, SWDIO ani SWCLK.** Sonda pres trizilovy
DEBUG kabel stitek nenapaji. Nespojujte dva ruzne zdroje paralelne.
Nejdriv pri vypnutem napajeni pripravte zapojeni, pote spolecnou zem a signaly;
pred programovanim napajeni znovu zmerte.

## 3. SWD zapojeni

Pouzijte port **D / DEBUG**, nikoli UART port U.

| Debug Probe | Funkce | SOLUM PCB |
| --- | --- | --- |
| SC / SWCLK | hodinovy signal SWD | CLK / SWCLK |
| GND (prostredni kontakt 3pin konektoru) | spolecna zem | GND / BAT- po overeni multimetrem |
| SD / SWDIO | obousmerna data SWD | DIO / SWDIO |
| zadny napajeci pin | samostatne napajeni | baterie na BAT+ a BAT- |

U oficialniho kabelu Raspberry Pi dokumentace uvadi SC oranzovy, GND cerny,
SD zluty. U opravovaneho kabelu barvy nemusi souhlasit; overte kontinuitu.
Nas problem se SWD vyresila oprava konektoru. Neprehazujte zivymi vodici
nahodne signaly. Trizilovy Debug Probe kabel neobsahuje NRST.
RST ploska na konkretni desce je samostatny signal a neni nutna pro zakladni
trivodicove zapojeni; nikdy na ni neprivadejte napajeci napeti.

```text
PC USB -------- Raspberry Pi Debug Probe, port D
                         SC -------- CLK
                         SD -------- DIO      SOLUM PCB
                        GND -------- GND ----- BAT-
                                                |
                                    baterie - --+
                                    baterie + ----- BAT+
```

Zdroj k sonde: [Raspberry Pi Debug Probe dokumentace](https://www.raspberrypi.com/documentation/microcontrollers/debug-probe.html).

## 4. Priprava Pythonu

V koreni repozitare, PowerShell:

```powershell
py -3 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe -m pyocd pack install EFR32BG22
.\.venv\Scripts\python.exe -m pyocd list
```

Poznamenejte si UID vlastni sondy. Nase sonda mela UID `E66480454F4A5637`,
ale tento identifikator nekopirujte pro jinou sondu. V prikladech nize nahradte
`VASE_UID` skutecnym UID. Skripty nic nehledaji podle pevneho UID autora.

## 5. Nejdriv overit linku bez mazani

```powershell
.\.venv\Scripts\python.exe scripts/probe.py --uid VASE_UID dp
```

Ocekavany DPIDR tohoto MCU je `0x6ba02477`. Bez platne odpovedi nepokracujte:
zkontrolujte napajeni, GND, pajeni, konektor a signaly. Vychozi frekvence skriptu
je zamerne nizka, 5000 Hz. Neni to rychlost prenosu BLE.

```powershell
.\.venv\Scripts\python.exe scripts/probe.py --uid VASE_UID core
```

Na pristupnem kusu projde halt a CPUID `0x410fd214`; skript nakonec provede
reset, aby nezustal stitek zastaveny. Pokud DPIDR funguje, ale core ne,
muze jit o debug lock, problem napajeni, kontaktu nebo spanku. Samotne
`No cores were discovered` neni spolehlivy dukaz zamceni.

## 6. Prvni standardni smazani originalniho kusu

Tento krok **nenavratne smaze puvodni aplikaci a RAM**. Nespoustejte jej
na funkcni referenci ani pri kazde aktualizaci. Pouzivame standardni prikaz
Silicon Labs **Device Erase**, nikoli cteni chraneneho originalniho FW.
Funguje pouze, kdyz jej konfigurace zarizeni dovoluje.

Projektovy skript vychazi z CMSIS-DAP/DCI postupu pouziteho s nasi RPi sondou.
Nejdriv pouze stav:

```powershell
.\.venv\Scripts\python.exe scripts/device_erase.py --uid VASE_UID
```

Teprve pro zamceny vlastni kus urceny k preprogramovani:

```powershell
.\.venv\Scripts\python.exe scripts/device_erase.py --uid VASE_UID --erase
```

Overeny historicky vypis byl `Lock bits: 0x00000027` a `Erase resp: ['0x4']`.
Neni to univerzalni hodnota vsech stitku. Pokud je Device Erase zakazan nebo
je odpoved jina, skript skonci chybou; nepokracujte flashovanim a nepokousejte
se menit OTP nastaveni. DCI AP je pro overeny kus 1; neni automaticky
prehledavan ani menen. Nova CLI obalka a validace nejsou znovu hardwarove otestovane.

Alternativa s **kompatibilnim J-Link/Silicon Labs debug adapterem** a oficialnim
Simplicity Commanderem (nepredpokladejte podporu RPi Debug Probe v Commanderu):

```powershell
commander security status --device EFR32BG22C224F512GM32
commander security erasedevice --device EFR32BG22C224F512GM32
```

Pri vice adapterech vyberte adapter podle jeho serioveho cisla v Commanderu.
Chovani standardniho erase a zachovani userdata/OTP popisuje
[oficialni dokumentace Silicon Labs](https://docs.silabs.com/simplicity-commander/latest/simplicity-commander-commands/security-commands).
Prikazy Commanderu s RPi sondou v tomto projektu netvrdime jako otestovane.

## 7. Fyzicky power-cycle a kontrola

Odpojte **veskere napajeni stitku** asi na 10 sekund a znovu pripojte.
Odpojeni USB sondy nestaci, pokud stitek stale napaji baterie.

```powershell
.\.venv\Scripts\python.exe scripts/probe.py --uid VASE_UID core
.\.venv\Scripts\python.exe scripts/probe.py --uid VASE_UID blank
.\.venv\Scripts\python.exe scripts/probe.py --uid VASE_UID identity
```

`blank` kontroluje prvnich 16 B aplikace na `0x00000000`, kde po erase
ocekava FF; nejde o dukaz prazdnosti kazdeho bajtu cele flash.
Pote prectete userdata panelu (skript pouziva Python zadany parametrem):

```powershell
powershell -File scripts/read_panel_profile.ps1 -ProbeUid VASE_UID -Python .\.venv\Scripts\python.exe
```

Profil big: `ctrlType=0x2C`, `colorType=0x03`, `480x800`, `tagType=0x7B`,
LED ano, bez tlacitek. Ocekavame zachovane userdata, ale skutecny vypis
vzdy overte. Profil neopravujte zapisem odhadnutych hodnot.

## 8. Build spravne varianty a flash

Nejdriv sestavte zdroje podle [BUILD_A_STAV.md](BUILD_A_STAV.md).
Nesestavujte nahodne posledni `.bin` z jineho panelu. Pro big vznikne
`Solum_big_v0_1/cmake_gcc/build/base/Solum_big_v0_1.bin`.

```powershell
.\.venv\Scripts\python.exe scripts/probe.py --uid VASE_UID flash --firmware Solum_big_v0_1/cmake_gcc/build/base/Solum_big_v0_1.bin
```

Skript pouziva normalni pyOCD load, vypina automaticke odemykani, pro `.bin`
zadava adresu `0x0` a po uspechu resetuje MCU. Vstup muze byt take `.hex`,
`.elf` nebo `.out` s adresami uvnitr souboru. **Muze trvat priblizne 10 minut.**
Neodpojujte napajeni a neberte tichy terminal za dukaz zamrznuti.

Pro citlivou linku lze pred podprikaz pridat `--frequency 1000`. Pri chybe
nejdriv opravte kontakt/napajeni a opakujte stejny load; pyOCD umi preskocit
shodne stranky. Nemazte cely stitek znovu jen kvuli jedne chybe zapisovani.

## 9. BLE a prvni obraz

Po resetu big FW otevre 5min servisni okno. Sonda uz pro BLE neni potreba.
Nenechavejte soubezne pripojeny telefon/hub/watchery ke stejnemu stitku.

```powershell
.\.venv\Scripts\python.exe scan_ble_adverts.py --timeout 15 --contains SOLUM
.\.venv\Scripts\python.exe hub_v0/solum_hub_v0.py --scan-timeout 12 --response-timeout 30 info --device AA:BB:CC:DD:EE:FF
.\.venv\Scripts\python.exe send_big_panel_image.py obraz.png --device AA:BB:CC:DD:EE:FF --scan-timeout 660 --response-timeout 240 --fit contain
```

Adresu nahradte hodnotou ze scanu/identity. Big jmeno ma tvar `SOLUM-Bxxxx`.
Sender se pripojuje ihned pri nalezeni, ne az po celkovem vyprseni scanu.
Vstup se vejde do landscape plochy 800x480; `contain` zachova cely obraz,
`cover` jej oreze, `--rotate 90` otoci zdroj. PNG pruhlednost se sklada na
bile pozadi; pro cerne pridejte `--background black`.

Pro ctyrbarevny test misto obrazku:

```powershell
.\.venv\Scripts\python.exe send_big_panel_debug.py --device AA:BB:CC:DD:EE:FF --response-timeout 240
```

Ocekavany big prenos: 96000 B a 1264 chunku. `display_state=6` je odpoved
prenosoveho protokolu, **nikoli nezavisle potvrzeni dokoncene waveformy**.
Pockejte na fyzicke prepsani celeho panelu (desitky sekund) a zkontrolujte
barvy, orientaci a odstraneni puvodniho obrazu. Pokud se obraz nezmeni,
neoznacujte instalaci za uspesnou jen podle BLE odpovedi.

### Samostatny test maleho 360x184 panelu

Po sestaveni s `-Panel small` flashujte `solum_tag_fw_v0.bin` z maleho projektu.
Pro obraz pouzijte jeho sender, nikoli big sender:

```powershell
.\.venv\Scripts\python.exe hub_v0/solum_hub_v0.py --scan-timeout 15 --response-timeout 60 set-bitmap --device AA:BB:CC:DD:EE:FF --image maly_obraz_360x184.png
```

Ocekavana velikost 2bpp male bitmapy je 16560 B. Dalsi postup kontroly
skutecneho prepsani je stejny. Jde o experimentalni zdroje `0.2.4lp`,
ne o zpetne overeny binarni build historicke verze `0.2.3`.

## 10. Caste problemy

| Projev | Co overit |
| --- | --- |
| Sonda je v USB, ale neni DPIDR | Stitek ma samostatne napajeni, spolecnou zem, spravne DIO/CLK a kontakt v konektoru. |
| DPIDR ano, core ne | Stav locku, fyzicky power-cycle, baterie, kontakt; nepredpokladat automaticky poskozeny FW. |
| SWD `No ACK` / `FAULT ACK` | Nizsi frekvence, kratke vodice, studeny spoj, stabilita napajeni. |
| BLE neni videt | Boot okno skoncilo; aktualni big FW spi asi 10 minut mezi 30s okny. Pro servis udelat power-cycle. |
| GATT `Unreachable` | Blizkost stitku, jiny klient, reklama uz usnula, baterie; pripadne sender `--use-cached-services`. |
| Obraz zustal sedy/castecny | Spravny panel/driver, BUSY polarita, dokonceni waveformy a napajeni behem refresh. |
| Po diagnostice se nic nedeje | Reset MCU; haltovane jadro neprovozuje BLE. |
| Otaznik misto ceskeho znaku | Renderovat UTF-8/Unicode do bitmapy pred odeslanim; v inline skriptu pouzit napr. `\u010c` pro C s hackem. |

Pro big/JD je overena ready uroven BUSY=1. Neprebirejte BUSY polaritu z maleho
panelu. Pred zavrenim krytu nejdriv overte realny obraz a fungovani na baterii.
