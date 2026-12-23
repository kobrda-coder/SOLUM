# Puvod a licence

Tento repozitar kombinuje vlastni aplikacni kod a generovane soubory Silicon Labs.
Puvodni copyright a licencni hlavicky zustavaji zachovane. Neni zde udelena
jedna nova licence, ktera by prepsala prava autoru jednotlivych casti.

- Silicon Labs: projekt vychazi z Bluetooth SoC Empty a SDK 2025.12.2.
  Generovane soubory a sablony maji vlastni podminky uvedene v hlavickach.
  SDK zdroje, binarni knihovny a instalatory se zde nesiri; ziskejte je od
  [Silicon Labs](https://www.silabs.com/developers/simplicity-studio).
- OpenEPaperLink / EFR32xG22 tag firmware: JD init/refresh sekvence byly
  odvozeny z `oepl_display_driver_jd.c` projektu `Tag_FW_EFR32xG22`.
  Jeho README uvadi **CC BY-NC-SA 4.0** pro casti mimo Silicon Labs SDK.
  Odvozene display casti je nutne pouzivat s odpovidajicim uvedenim puvodu,
  nekomercne a se zachovanim podminek share-alike. Tento repozitar netvrdi
  obecne povoleni komercni redistribuce.
  [OpenEPaperLink/Tag_FW_EFR32xG22](https://github.com/OpenEPaperLink/Tag_FW_EFR32xG22),
  [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/).
- Python zavislosti pyOCD, Bleak a Pillow se instaluji oddelene; plati jejich licence.
- Android projekt obsahuje Gradle Wrapper (Apache-2.0); viz
  [Gradle licence](https://github.com/gradle/gradle/blob/master/LICENSE).
  Android a Windows sestaveni pouzivaji prislusne SDK/framework licence;
  soukrome podpisove klice, lokalni konfigurace a data uzivatelu se nesiri.

Originalni SOLUM firmware ani jeho dumpy nejsou soucasti repozitare.
SOLUM a Raspberry Pi jsou oznaceni svych vlastniku; nejde o jejich oficialni produkt.
