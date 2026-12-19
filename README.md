# DBL Equip Scanner (Android)

Application Android **en lecture seule** qui scanne votre écran en direct pendant *Dragon Ball Legends*, analyse les équipements via **OCR hors-ligne (Google ML Kit)** + détection colorimétrique HSV des emplacements, et affiche un **HUD flottant compact** appliquant toutes vos règles de sécurité et d'optimisation vers **Z, Z+ et Divin**.

> **100 % hors-ligne :** aucune permission `INTERNET`. L'automatisation tactile (`AccessibilityService`) est **désactivée par défaut** et ne fonctionne que lorsque vous l'activez explicitement depuis le HUD après avoir accepté l'avertissement.
>
> **Avertissement compte :** l'automatisation des clics dans *Dragon Ball Legends* peut enfreindre les conditions d'utilisation de Bandai Namco et exposer le compte à une sanction (bannissement).

---

## Fonctionnalités incluses

1. **Capture d'écran en direct (`MediaProjection`)** — Foreground Service compatible Android 10 à 15 (`foregroundServiceType="mediaProjection"` + callback obligatoire).
2. **Auto-amélioration tactile (`AutoUpgradeAccessibilityService` + `AutoUpgradePlanner`)** :
   - Parcourt automatiquement la **grille de la boîte d'équipements** (page par page avec défilement), ouvre chaque pièce, passe les **Slot 1 verts** (retour liste), débloque **S2 puis S3**, lance **Améliorer / Relancer / Sécurisée** grâce aux **coordonnées OCR exactes** des boutons (ML Kit `boundingBox`).
   - **Arrêt d'urgence immédiat** (`STOP AUTO` sur le HUD) et garde-fous absolus avant chaque geste : zéro Cristaux du temps, zéro vente auto, pause sur `< 30` gommes / `< 150 M` zénis / `< 500` âmes / erreur réseau `> 15 s` / boîte pleine / écran flou / pop-up / **50 tentatives** / gomme dorée (`< 3 %`).
2. **Détection anti-erreur** :
   - Mesure de netteté (variance du Laplacien) → **STOP** si image floue.
   - Détection OCR (FR & EN) des pop-ups bloquants, erreurs réseau (minuteur `> 15 s`), boîte pleine, dialogue de vente et demandes de Cristaux du temps.
3. **Analyse des équipements** :
   - Couleur des 3 pastilles (**Vert / Or / Rouge / Verrouillé**) dans des zones calibrables (`Mire`).
   - Extraction des pourcentages `actuel / max`, catégorie (Standard, Argent, Or, Unique, Éveillé), rang (`D` à `Divin`), étoiles (`★`), couleur d'élément, tags connus, bonus **Bonanza / Ultra Bonanza** et ressources avec suffixes `K / M / B / Md` (**Gommes / Zénis / Âmes / CC**).
4. **Moteur de règles & recommandation Top 3** :
   - Interdiction absolue de dépenser des **Cristaux du temps**.
   - Blocage des gommes sur **Slot 1 vert** (sauf équipement **Unique** inscrit dans votre liste blanche).
   - Seuil « Or élevé » configurable pour les **équipements éveillés** (défaut : `90 %`).
   - Pause automatique si **Gommes < 30**, **Zénis < 150 M**, **Âmes < 500**, boîte pleine, erreur réseau `> 15 s`, vente détectée ou palier de **50 tentatives** atteint.
   - Déblocage **S2 puis S3**, ciblage du slot le plus faible, **palier rouge** sur Slot 3 d'un Unique, transition **sécurisée à 85 %** et recommandation **gomme dorée garantie à < 3 % du max**.
   - Priorisation **Ultra Bonanza** vs pièces **PvP** hors événement.
   - Recommandation **Top 3** intégrée (`EquipmentRecommender.kt`) : éligibilité stricte, hiérarchie Unique > Éveillé > Pur, pondération par rôle et maintien d'au moins 1 statistique pure.
5. **HUD flottant compact & Mire temps réel (`OverlayHudController.kt`)** :
   - Affiche l'étape en cours, le personnage/équipement, l'état S1/S2/S3 + rang visé, les ressources, les alertes/confirmations et la prochaine action.
   - Boutons **Scan**, **Pause/Reprendre**, **Mire** (les 3 cercles S1/S2/S3 suivent vos sliders en direct !) et **Réduire (`−`) / Fermer (`✕`)**.

---

## Architecture du projet

```text
app/src/main/java/com/dbl/equipscanner/
├── analysis/
│   ├── DblOcrParser.kt         # Parseur OCR FR/EN (ressources, rang, Bonanza, alertes)
│   ├── ScreenAnalyzer.kt       # Orchestration ML Kit + couleur + netteté
│   └── SlotColorDetector.kt    # Classification HSV S1/S2/S3 + variance Laplacien
├── data/
│   ├── EquipmentCatalogRepository.kt # Catalogue Top 3 JSON éditable hors-ligne
│   └── ScannerPreferences.kt         # Seuils, liste blanche et mire ROI
├── engine/
│   ├── DblRuleEngine.kt        # Moteur de règles pur Kotlin (testé par JUnit)
│   └── EquipmentRecommender.kt # Recommandation Top 3 (éligibilité, rôle, stat pure)
├── model/
│   └── DblModels.kt            # Modèles de données typés
├── service/
│   ├── OverlayHudController.kt # HUD flottant déplaçable + mire de calibration
│   ├── ScanHistoryStore.kt     # Historique des 20 derniers scans & OCR brut
│   ├── ScanStateBus.kt         # Flux d'état temps réel Service -> UI
│   └── ScreenScanService.kt    # Service MediaProjection Android 14/15
└── ui/
    ├── CalibrationGuideView.kt # Cercles visuels S1/S2/S3 non tactiles
    └── MainActivity.kt         # Permissions, seuils, modes Bonanza/PvP, simulateur
```

---

## Compiler l'APK

Aucun SDK Android / JDK n'étant installé sur ce poste, vous avez **deux options** :

### Option A — GitHub Actions (sans rien installer sur le PC)
1. Créez un dépôt vide sur GitHub puis poussez ce dossier (déjà initialisé en Git) :
   ```powershell
   git remote add origin https://github.com/<VOTRE_COMPTE>/dbl-equip-scanner.git
   git branch -M main
   git push -u origin main
   ```
2. Le workflow [build-apk.yml](.github/workflows/build-apk.yml) exécute automatiquement les tests unitaires (`DblRuleEngineTest`) et génère l'APK.
3. Téléchargez `dbl-equip-scanner-debug-apk` dans l'onglet **Actions → Artefacts**.

### Option B — Android Studio (local)
1. Installez **Android Studio** (inclut JDK 17 + Android SDK 35).
2. Ouvrez le dossier `dbl-equip-scanner`.
3. Laissez Gradle synchroniser les dépendances.
4. Lancez **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. L'APK se trouve dans `app/build/outputs/apk/debug/app-debug.apk`.

---

## Installation & calibration sur Android

1. Installez `app-debug.apk` sur votre téléphone Android (version 8.0+ / Android 10–15 recommandé).
2. Ouvrez **DBL Equip Scanner**.
3. Appuyez sur **Autoriser overlay** et activez *« Autoriser l'affichage par-dessus d'autres applications »*.
4. Appuyez sur **Démarrer scan**, acceptez la capture d'écran (option *« Tout l'écran »* sur Android 14/15).
5. Ouvrez *Dragon Ball Legends* sur une fiche d'équipement, puis touchez **Mire** sur le HUD flottant :
   - Les cercles **cyan (`S1 / S2 / S3`)** servent à lire la couleur des pastilles ; ajustez **Hauteur Y**, **Position X de S1** et **Espacement** si besoin.
   - Les cercles **ambre (`1..15`)** montrent les cases de la grille ouvertes en mode **AUTO**.
6. *(Optionnel — Mode AUTO)* : dans l'app, appuyez sur **Activer Accessibilité** → activez **DBL Equip Scanner** dans les paramètres Android *(sur Android 13–15, si l'option est grisée pour un APK installé hors Play Store : Paramètres → Applications → DBL Equip Scanner → ⋮ → **Autoriser les paramètres restreints**)*, puis ouvrez la boîte d'équipements et touchez **Lancer AUTO**. Touchez **STOP AUTO** à tout moment pour couper immédiatement.
7. Utilisez **Simuler un diagnostic** dans l'app pour tester vos seuils à tout moment.
