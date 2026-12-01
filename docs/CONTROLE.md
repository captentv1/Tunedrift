# Contrôle de la refonte — est-ce que chaque partie respecte ce que Dorra a demandé ?

Contrôleur indépendant : ce fichier ne code rien, il compare le **code réel** de chaque PR aux demandes de Dorra
(1er décembre 2026) et aux lignes de `docs/AUDIT-2.0.md` (PR #58). Mis à jour à chaque passage.

**Dernier passage : 1er décembre 2026, 17 h 50 UTC.** `main` = **2.7.2.0** : formats (#60), audit (#58), playlists
dynamiques (#61), bugs + recherche plus rapide (#57), tests émulateur fiables (#66, 2.7.0.2) et bibliothèque (#63)
fusionnés. PR ouvertes : #59 pochettes (2.7.3.0), #64 lecture (2.7.1.0), #65 fin de la partie B (2.7.4.0).

> Le test émulateur « song 2 plays » qui faisait échouer 2.7.0.0 et 2.7.0.1 est réglé par #66 (2.7.0.2, « Lecture relance
> une file terminée, tests émulateur fiables ») : le run de `main` dc97250 passe tous les tests.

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

### A — Pochettes et infos des fichiers (PR #59, ouverte en 2.7.3.0, et une part dans #60)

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

### B — Formats et moteur de téléchargement (PR #60, fusionnée en 2.6.0.0 ; PR #65 ouverte pour le reste)

Les lignes ❌ ci-dessous sont toutes annoncées par #65 (2.7.4.0) ; elles passeront ✅ à sa fusion.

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
| Radio Spotify (onglet + « Radio du titre ») | ❌ L'écran Import annonce « Spotify (playlists, radios, artists) », mais le code n'a ni radio par titre ou artiste (~50 titres), ni « Radio du titre » dans le menu : seul un lien de playlist « radio » déjà faite par Spotify s'importe, comme une playlist |
| Chaîne YouTube | ✅ (`Importer.channelLists` : ses vidéos et ses playlists, au choix) |
| Fichiers m3u / csv / txt | ✅ (« Open a file », sélecteur Android ; csv Exportify/TuneMyMusic/Soundiiz) |
| Apple Music, SoundCloud | ❌ |
| Playlists populaires d'Explorer, recherche dans une catégorie | ❌ |
| Transfert vers Spotify / YouTube | ❌ |

### D — Bibliothèque et listes (PR #63, fusionnée en 2.7.2.0)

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

### Bugs (PR #57, fusionnée en 2.7.0.1)

✅ Les correctifs annoncés sont dans le code (`Online.enqueue` sous verrou, `refreshStream`, `streamSong`,
`MediaController.Listener.onDisconnected`). Reste un bug vu sur les captures et non traité ici : le lecteur sans
pochette en streaming (traité par #59).

## Conflits entre les fils

1. **💥 #64 recule de version.** Elle est en 2.7.1.0 alors que `main` est déjà en 2.7.2.0 ; #59 (2.7.3.0) et #65
   (2.7.4.0) suivent. Règle : chaque fil prend le numéro suivant de `main` au moment où il fusionne.
2. **Conflits avec `main`** : à chaque fusion, les PR restantes refont la fusion de `main` et leurs tests
   (`CHANGELOG.md`, `server/mfp_server.py` toujours ; `Online.kt`, `Rows.kt`, `NowPlaying.kt` souvent).
3. ✅ **Pochettes des titres non téléchargés des playlists dynamiques** : réglé dans #59 (`Rows.Art` cherche la
   pochette en ligne d'un titre `tdstream://` sans adresse de pochette). Pas encore dans `main`.
4. ✅ **Même titre dans deux playlists dynamiques** : réglé dans `main` par #57 (`Online.twins` : téléchargé une fois,
   placé dans chaque playlist).
5. ✅ **Paroles des titres `tdstream://`** : réglé dans `main` (`NowPlaying.streamSong` lit `Remote.parse`).
6. ✅ **File gardée entre deux sessions** : compatible dans `main` (les `http…` retirés, les `tdstream://` gardés).

## Ce qui manque encore (à confier)

- Partie A : titre/artiste corrigés d'après Spotify avant d'écrire, source Spotify/iTunes HD, « corriger les
  albums » et « synchroniser les paroles » sur toute la bibliothèque, réglage global « raccourcir les albums ».
  (#59 ajoute « Find all missing covers » sur toute la bibliothèque.)
- Partie B : rien, si #65 fusionne (extraits de 30 s, sources de secours YouTube/SoundCloud, son saturé signalé,
  deux versions gardées, numérotation dans l'ordre, pause globale, plusieurs playlists à la fois, sélecteur de
  dossier, conversion de fichiers existants, diagnostic et nettoyage : tout est annoncé dans #65).
- Partie C : Radio Spotify par titre ou artiste et « Radio du titre » (annoncée à l'écran, absente du code),
  Apple Music, SoundCloud, playlists populaires et recherche dans une catégorie d'Explorer, transfert vers
  Spotify/YouTube. Repris par le fil « Importer des playlists Spotify ».
