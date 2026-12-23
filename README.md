# SOLUM: vlastni BLE firmware pro e-paper stitky

Cesky prakticky navod pro SOLUM s MCU **EFR32BG22C224F512GM32** a sondou
**Raspberry Pi Debug Probe (CMSIS-DAP)**. Projekt obsahuje nase firmware zdroje,
skripty pro SWD a BLE a zkusenosti z fyzicky vyzkousenych stitku.
Nejde o oficialni firmware ani projekt spolecnosti SOLUM.

## Nejdriv vyberte spravny panel

| Varianta | Projekt | Logicky obraz | Poznamka |
| --- | --- | --- | --- |
| Maly | `solum_tag_fw_v0` | 360 x 184 | Historicka vyvojova vetev; zdroje nejsou oznaceny za presnou kopii drive nasazeneho binarniho buildu 0.2.3. |
| **big** | `Solum_big_v0_1` | **480 x 800** | JD BWRY 7.5", `ctrlType=0x2C`, `colorType=0x03`; landscape 800 x 480. |

Stejny MCU neznamena stejny panel. Firmware a sender obou variant nejsou
zamenitelne. Zacnete [navodem od zapojeni po prvni obraz](docs/ZPROVOZNENI.md).
Detaily o sestaveni a soucasnych omezenich jsou v [BUILD a stav FW](docs/BUILD_A_STAV.md).
Hotovy [navod pro obrazky z PC a Androidu](docs/OBRAZKY_PC_ANDROID.md)
popisuje Python sender, grafickou Windows aplikaci i Android aplikaci.
Testovaci [Android APK ke stazeni](downloads/SolumLabelStudio-debug.apk).
Sestaveny [Windows ZIP](downloads/SolumLabelStudio-windows.zip) vyzaduje .NET 7 Desktop Runtime.

## Co je potreba

- Kompatibilni SOLUM stitek a pristup na jeho PCB.
- Raspberry Pi Debug Probe, datovy USB kabel a kabel do portu **D / DEBUG**.
- Tri kratke vodice SWDIO, SWCLK a GND; pajeni nebo spolehlive pogo kontakty.
- Puvodni bateriove napajeni stitku, pripadne regulovany zdroj odpovidajici
  puvodnimu napeti; multimetr a izolace odkrytych spoju.
- Windows, Python 3.10+ a pyOCD s CMSIS-Packem BG22.
- Pro sestaveni ARM GCC, CMake, Ninja a Silicon Labs Simplicity SDK 2025.12.2.
- Bluetooth LE adapter pro PC, pripadne telefon pro kontrolu reklamy.

## Struktura

- `docs/`: zapojeni, napajeni, prvni standardni Device Erase, build, flash a test.
- `scripts/device_erase.py`: projektovy CMSIS-DAP pristup k standardnimu
  destruktivnimu DCI Device Erase, pouze pokud je Device Erase povolen.
- `scripts/probe.py`: kontrola sondy, DPIDR/core, identita, flash a reset.
- `scripts/read_panel_profile.ps1`: cteni zachovaneho SOLUM userdata profilu.
- `scripts/build.ps1`: sestaveni zvoleneho projektu s externim SDK/toolchainem.
- `send_big_panel_image.py`: prevod obrazku a odeslani na big panel.
- `send_big_panel_debug.py`: barevny test big panelu a sdilena BLE komunikace.
- `hub_v0/solum_hub_v0.py`: info/ping a historicky sender pro maly panel.
- `android_aplikace/`: Android editor a BLE uploader pro maly i big panel.
- `pc_aplikace/`: Windows WPF uploader pro oba profily panelu.
- `downloads/`: Android APK, Windows ZIP a kontrolni soucty.

## Stav overeni

Big panel fyzicky fungoval, vcetne ctyr barev a BLE prenosu 96000 B.
Aktualni big zdroje hlasi `0.3.9n`; obsahuje experimenty s NFC detekci.
Probuzeni prikazem zapsanym pres NFC **neni implementovane ani overene**.
Zivotnost baterie zatim neni dolozena merenim spotreby; neslibujeme roky provozu.
SWD postup byl pouzit na konkretnich deskach, nikoli na vsech modelech SOLUM.
Zde nove zabalene skripty byly kontrolovany lokalne, ale cela instalace nebyla
znovu provedena na prazdnem PC a dalsim fyzickem stitku.

Repozitar neobsahuje originalni SOLUM firmware, pametove dumpy, uzivatelske
databaze, instalatory ani proprietarni SDK knihovny. Firmware se sestavuje lokalne.
Licencni puvod a podminky viz [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
