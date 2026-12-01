# Contrôle de la refonte — est-ce que chaque partie respecte ce que Dorra a demandé ?

Contrôleur indépendant : ce fichier ne code rien, il compare le **code réel** de chaque PR aux demandes de Dorra
(1er décembre 2026) et aux lignes de `docs/AUDIT-2.0.md` (PR #58). Mis à jour à chaque passage.

**Dernier passage : 1er décembre 2026, 17 h 25 UTC.** `main` = **2.7.0.1** : formats (#60), audit (#58), playlists
dynamiques (#61) et bugs + recherche plus rapide (#57) fusionnés. PR ouvertes : #59 (2.7.1.0), #63 (2.7.1.0), #64 (2.7.3.0).

> **💥 `main` 2.7.0.0 a échoué au test émulateur** (« song 2 plays » : le premier « titre suivant » après « tout
> lire en aléatoire » ne joue pas dans les 4 s). La publication de l'APK 2.7.0.0 a donc été **sautée**. Le même
> test passait sur 2.6.0.0. Le changement suspect est la PR #61 (lecteur passé par `ResolvingDataSource` +
> `prefetchNext`). Il échoue aussi sur les PR fusionnées avec ce `main` (#62, #60 relancée). À vérifier sur 2.7.0.1.

Légende : ✅ fait · 🟡 partiel · ❌ oublié · 💥 cassé ou risque de casse · ⏳ pas encore commencé.

## Les demandes de Dorra, une par une

| # | Demande (ses mots) | Où | État | Ce qui a été vérifié |
|---|---|---|---|---|
| 1 | « même les musiques non téléchargées, une pochette lors de la lecture » | PR #59 | 🟡 | `Rows.rememberStreamCover` + `Artwork.forStream` : la pochette d'un titre écouté en ligne est cherchée sur Deezer (titre + artiste) quand la page n'en donne pas. Les captures de Dorra (2.5.0.1, « Can You Feel It ») montrent une note de musique dans le lecteur alors que la liste Discover a la pochette : c'est bien le bug que #59 vise. **Pas encore prouvé sur téléphone** ; le test émulateur ne vérifie que la notification d'un fichier local, pas le lecteur d'un titre en streaming. |
| 2 | « réduire le temps de recherche » | PR #57 (fusionnée, 2.7.0.1) | ✅ | Résultats en ligne sans appuyer sur Entrée, recherche répétée instantanée, plus de seconde recherche au moment de lire. Pas encore mesuré sur téléphone. |
| 3 | « FLAC n'est plus disponible, les autres options non plus » | PR #60 (fusionnée) | ✅ | `Convert.kt` : MP3 320/256/192/128, AAC 256, FLAC, ALAC, WAV (FFmpegKit), AAC et Opus d'origine. `Prefs.dlFormat` est enfin lu (`Online.run` → `Formats.of`). |
| 4 | « les options cachées de la 2.0 / 1.x ont disparu » | PR #60 | 🟡 | Revenus : silences, même volume, pochette, infos d'album, .lrc, feat., majuscules, durée, déjà présent, un dossier par playlist, .m3u8, noms de fichiers, Wi-Fi seulement. **Toujours absents** : extraits de 30 s rejetés, son saturé signalé, sources de secours (YouTube Music, SoundCloud), plusieurs versions d'un titre, numérotation dans l'ordre de la playlist (le n° de piste vient de l'album Deezer, pas de la position), sélecteur de dossier Android, pause globale, conversion de fichiers existants, diagnostic. |
| 5 | « les différents types pour optimiser le téléchargement » | PR #60 | ✅ | Taille estimée par format affichée, « Best / Data saver », fréquence 44,1 kHz ou source pour le sans perte. |
| 6 | « pas d'image pour les musiques, c'est le point principal » | PR #59 | 🟡 | Pochette en ligne pour tout titre sans image (fichier, streaming), gardée sur le téléphone, et donnée à Android (notification, écran verrouillé, Auto, widgets). **Reste de la partie A** : Deezer seulement (pas de Spotify ni iTunes HD), pas de bouton « pochettes originales » / « corriger les albums » sur toute la bibliothèque. |
| 7 | « playlists dynamiques, importer depuis Spotify, dans ma galerie, écouter à la file ou télécharger » | PR #61 (fusionnée, 2.7.0.0) | ✅ | `Remote.kt` : une playlist importée garde tous ses titres, ceux absents du téléphone sont lus en ligne (`tdstream://`), téléchargeables en bloc ou un par un, resynchronisée avec la source. Voir conflits 💥 ci-dessous avant fusion. |
| 8 | « tu finis toute la refonte, tu n'oublies aucun point » | toutes | 🟡 | D (#63) et E (#64) couvrent toutes leurs lignes. A, B et C laissent encore des lignes ❌ de l'audit (voir plus bas). |
| 9 | « corrige les bugs » | PR #57 | ✅ | Téléchargements bloqués sur « queued », streaming qui s'arrête après une pause, paroles des titres en streaming, boutons morts après arrêt du lecteur, lecture depuis le casque juste après le démarrage. |
| 10 | « une partie = un fil, un schéma principal d'abord » | PR #58 | ✅ | `docs/AUDIT-2.0.md` : audit fichier par fichier et schéma A à E. |
| 11 | « pas de priorités » | PR #58 (fusionnée) | ✅ | L'audit dit maintenant « Aucune priorité entre les parties ». |

## Par partie (lignes de l'audit)

### A — Pochettes et infos des fichiers (PR #59, 2.5.1.0, et une part dans #60)

| Ligne de l'audit | État |
|---|---|
| Pochette visible dans l'appli, lecteur, widgets, notification | ✅ (#59) — à confirmer sur téléphone |
| Pochette des titres écoutés en ligne | ✅ (#59) |
| Pochette des imports Spotify | ✅ (#59 au téléchargement via Deezer, #61 pour les titres non téléchargés) |
| Pochette Spotify / iTunes HD | 🟡 Deezer seulement (jusqu'à 1000 px dans #60) |
| Titre/artiste corrigés d'après Spotify avant d'écrire | ❌ |
| « Pochettes d'album originales » / « ajouter la pochette de l'album » en lot | ❌ |
| « Corriger les albums » sur toute la bibliothèque | ❌ |
| « Synchroniser les paroles » sur toute la bibliothèque | ❌ |
| Album, artiste d'album, année, genre, n° au téléchargement | ✅ (#60, option « Album info ») |
| feat. → artiste, majuscules | ✅ (#60) |
| Raccourcir les noms d'album longs (réglage global) | ❌ |

### B — Formats et moteur de téléchargement (PR #60, fusionnée en 2.6.0.0)

| Ligne de l'audit | État |
|---|---|
| MP3 320/192/128, FLAC, WAV, Opus, AAC 256, choix appliqué, FFmpeg | ✅ (+ MP3 256 et ALAC en plus) |
| Couper les silences | ✅ |
| Vérifier la durée | ✅ |
| Rejeter les extraits de 30 s | ❌ |
| Signaler un son saturé | 🟡 « Same loudness » évite la saturation, mais rien n'est signalé |
| Choix de la meilleure vidéo (pénalités live/cover/remix) | 🟡 inchangé |
| Sources de secours YouTube Music / SoundCloud | ❌ |
| Plusieurs versions d'un titre | ❌ |
| Numéroter dans l'ordre de la playlist | ❌ |
| Un dossier par playlist, `.m3u8` | ✅ |
| Sélecteur de dossier Android | ❌ (toujours du texte libre) |
| Pause globale | ❌ |
| Playlists téléchargées en même temps | ❌ |
| Convertir/réduire des fichiers existants | ❌ |
| Diagnostic / nettoyage des fichiers partiels | ❌ |

### C — Import et playlists dynamiques (PR #61, fusionnée en 2.7.0.0)

| Ligne de l'audit | État |
|---|---|
| Playlists Spotify dans la galerie, à la file ou téléchargeables | ✅ |
| Liens Spotify complets avec pochettes | ✅ avec le compte connecté ; 🟡 sans compte (page publique, ~100 titres) |
| Liste des imports : mettre à jour / oublier | ✅ synchro + resynchro auto après 12 h |
| Radio Spotify (onglet + « Radio du titre ») | ❌ |
| Chaîne YouTube | ❌ |
| Fichiers m3u / csv / txt | ❌ |
| Apple Music, SoundCloud | ❌ |
| Playlists populaires d'Explorer, recherche dans une catégorie | ❌ |
| Transfert vers Spotify / YouTube | ❌ |

### D — Bibliothèque et listes (PR #63)

| Ligne de l'audit | État |
|---|---|
| Listes intelligentes à règles (toutes les règles de la 1.x, tri, limite) | ✅ `Smart.kt`, `SmartEditor.kt` |
| Mixes « En boucle » et « Mix des favoris » | ✅ |
| Tris (année, genre, écouté récemment, note) | ✅ |
| Réordonner une playlist | ✅ |
| Aller aux autres artistes (jusqu'à 3) | ✅ |

Toutes les lignes D de l'audit sont couvertes. Pas encore testé sur téléphone.

### E — Lecture, son et réglages (PR #64)

| Ligne de l'audit | État |
|---|---|
| Fondu enchaîné | ✅ `Crossfade.kt` (second lecteur), `crossfadeSec` enfin utilisé |
| Tonalité | ✅ |
| Même volume à la lecture | ✅ (`sameVolume`) ; l'ancien réglage mort `replayGain` est supprimé |
| Mute | ✅ |
| Gestes sur la pochette | ✅ |
| Reprise sur casque (`resumeOnHeadset`) | ✅ maintenant branché |
| Taille du texte | ✅ |
| Désactiver la vérification des mises à jour | ✅ |

Toutes les lignes E de l'audit sont couvertes. Pas encore testé sur téléphone.

### Bugs (PR #57, 2.5.0.2)

✅ Les correctifs annoncés sont dans le code (`Online.enqueue` sous verrou, `refreshStream`, `streamSong`,
`MediaController.Listener.onDisconnected`). Reste un bug vu sur les captures et non traité ici : le lecteur sans
pochette en streaming (traité par #59).

## Conflits entre les fils (à régler avant de fusionner)

1. **💥 Encore deux numéros identiques.** Après renumérotation, **#59 et #63 sont toutes les deux en 2.7.1.0**
   (`main` = 2.7.0.0, #57 = 2.7.0.1, #64 = 2.7.3.0). Ordre proposé : #57 → 2.7.0.1, #59 → 2.7.1.0, #63 → 2.7.2.0,
   #64 → 2.7.3.0. Chaque fil prend le numéro suivant de `main` au moment où il fusionne.
2. **Conflits avec `main`** : à chaque fusion, les PR restantes doivent refaire la fusion de `main` et leurs tests
   (`CHANGELOG.md`, `server/mfp_server.py` toujours ; `Online.kt`, `Rows.kt`, `NowPlaying.kt` souvent).
3. **💥 Pochettes faites trois fois.** #59 (`Covers.kt`, Deezer, gardées sur le téléphone), #60 (`Deezer.full` au
   téléchargement, option « Cover ») et #61 (`Remote.withCovers`, Deezer) cherchent chacun la pochette à leur façon,
   aux **mêmes lignes** de `Online.run` (#59 et #60) et de `Rows.Art` / `NowPlaying` (#59 et #61). Il faut une seule
   source : `Covers` de #59, utilisée par #60 (déjà dans `main`) au téléchargement et par #61 pour les titres non téléchargés. Sinon,
   après fusion, un titre d'une playlist dynamique sans pochette Spotify garde la note de musique. **Toujours vrai
   dans `main` (2.7.0.0)** : `Rows.Art` renvoie `null` pour un titre `tdstream://` sans adresse de pochette. #59 doit
   brancher ce cas sur `Covers.find` en fusionnant `main`.
4. **💥 Doublons de téléchargement vs playlists dynamiques.** #57 ignore un titre déjà en file (clé artiste + titre).
   #61 place le fichier téléchargé à la place de son `tdstream://` grâce à `song.ref`. Le même titre dans deux
   playlists dynamiques : le second est ignoré par #57, donc **jamais remplacé** dans la seconde playlist.
   **Toujours présent** dans #57 après fusion de `main` (`Online.dlKey` ne tient pas compte de `song.ref`).
5. **💥 File gardée entre deux sessions.** #57 retire les titres en streaming (`http…`) de la file sauvegardée ;
   #61 restaure les `tdstream://`. Compatible tel quel (préfixes différents), mais à revérifier après la fusion.
6. **💥 Paroles des titres en ligne.** #57 (`streamSong`) ne marche que pour les adresses `http` : les titres
   `tdstream://` de #61 n'auront pas de paroles.
7. Fichiers touchés par 3 ou 4 PR à la fois : `Online.kt`, `PlaybackService.kt`, `NowPlaying.kt`,
   `PlayerConnection.kt`, `Rows.kt`. Chaque fil doit refaire ses tests après la fusion de la précédente.

## Ce qui manque encore (à confier)

- Partie A : correction en lot (albums, pochettes originales, paroles), titre/artiste d'après Spotify, source
  Spotify/iTunes HD.
- Partie B : extraits de 30 s, sources de secours, numérotation dans l'ordre, sélecteur de dossier, pause globale,
  plusieurs playlists à la fois, conversion de fichiers existants, diagnostic.
- Partie C : Radio Spotify, chaîne YouTube, fichiers m3u/csv/txt, Apple Music, SoundCloud, playlists populaires,
  transfert.
- Audit : retirer « Ordre conseillé » (pas de priorités).
