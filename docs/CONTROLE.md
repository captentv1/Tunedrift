# Contrôle de la refonte — est-ce que chaque partie respecte ce que Dorra a demandé ?

Contrôleur indépendant : ce fichier ne code rien, il compare le **code réel** de chaque PR aux demandes de Dorra
(1er décembre 2026) et aux lignes de `docs/AUDIT-2.0.md` (PR #58). Mis à jour à chaque passage.

**Dernier passage : 1er décembre 2026, 18 h 40 UTC.** `main` = **2.7.4.0** : formats (#60), audit (#58), playlists
dynamiques (#61), bugs + recherche (#57), tests (#66), bibliothèque (#63), pochettes (#59) et fin de la partie B
(#65) fusionnés. PR ouvertes : #64 lecture (2.7.3.0), #67 fin de la partie C (2.7.5.0), #68 test émulateur.

> **💥 L'APK 2.7.4.0 n'est pas publié** : le run de `main` 45e749d a échoué au test « the music goes on in the
> background » (la file de test arrivait à sa fin pendant la vérification ; l'appli n'est pas en cause). #68 corrige
> le test et republiera la 2.7.4.0.

Légende : ✅ fait · 🟡 partiel · ❌ oublié · 💥 cassé ou risque de casse · ⏳ pas encore commencé.

## Les demandes de Dorra, une par une

| # | Demande (ses mots) | Où | État | Ce qui a été vérifié |
|---|---|---|---|---|
| 1 | « même les musiques non téléchargées, une pochette lors de la lecture » | PR #59 (fusionnée, 2.7.3.0) | ✅ | `Rows.rememberStreamCover` + `Artwork.forStream` : la pochette d'un titre écouté en ligne est cherchée sur Deezer (titre + artiste) quand la page n'en donne pas. Les captures de Dorra (2.5.0.1, « Can You Feel It ») montrent une note de musique dans le lecteur alors que la liste Discover a la pochette : c'est bien le bug que #59 vise. Corrigé dans le code ; **pas encore vu sur téléphone** (le test émulateur ne vérifie que la notification d'un fichier local). |
| 2 | « réduire le temps de recherche » | PR #57 (fusionnée, 2.7.0.1) | ✅ | Résultats en ligne sans appuyer sur Entrée, recherche répétée instantanée, plus de seconde recherche au moment de lire. Pas encore mesuré sur téléphone. |
| 3 | « FLAC n'est plus disponible, les autres options non plus » | PR #60 (fusionnée) | ✅ | `Convert.kt` : MP3 320/256/192/128, AAC 256, FLAC, ALAC, WAV (FFmpegKit), AAC et Opus d'origine. `Prefs.dlFormat` est enfin lu (`Online.run` → `Formats.of`). |
| 4 | « les options cachées de la 2.0 / 1.x ont disparu » | PR #60 + #65 (fusionnées) | ✅ | #60 : silences, même volume, pochette, infos d'album, .lrc, feat., majuscules, durée, déjà présent, dossier par playlist, .m3u8, noms de fichiers, Wi-Fi. #65 : extraits de 30 s rejetés, sources de secours (YouTube, SoundCloud), son saturé signalé, deux versions gardées, numérotation dans l'ordre, pause globale, plusieurs playlists à la fois, sélecteur de dossier, conversion de fichiers, diagnostic et nettoyage. |
| 5 | « les différents types pour optimiser le téléchargement » | PR #60 | ✅ | Taille estimée par format affichée, « Best / Data saver », fréquence 44,1 kHz ou source pour le sans perte. |
| 6 | « pas d'image pour les musiques, c'est le point principal » | PR #59 (fusionnée) | ✅ | Pochette en ligne pour tout titre sans image (fichier, streaming, playlist dynamique), gardée sur le téléphone, donnée à Android (notification, écran verrouillé, Auto, widgets), et « Find all missing covers » pour toute la bibliothèque. **Reste de la partie A** (voir plus bas) : source Deezer seulement, correction des albums et des paroles en lot. |
| 7 | « playlists dynamiques, importer depuis Spotify, dans ma galerie, écouter à la file ou télécharger » | PR #61 (fusionnée, 2.7.0.0) | ✅ | `Remote.kt` : une playlist importée garde tous ses titres, ceux absents du téléphone sont lus en ligne (`tdstream://`), téléchargeables en bloc ou un par un, resynchronisée avec la source. Voir conflits 💥 ci-dessous avant fusion. |
| 8 | « tu finis toute la refonte, tu n'oublies aucun point » | toutes | 🟡 | B et D finies et fusionnées. E (#64) et C (#67) en PR. **Il reste des lignes ❌ dans la partie A** et le transfert vers YouTube (C), sans fil dessus. |
| 9 | « corrige les bugs » | PR #57 | ✅ | Téléchargements bloqués sur « queued », streaming qui s'arrête après une pause, paroles des titres en streaming, boutons morts après arrêt du lecteur, lecture depuis le casque juste après le démarrage. |
| 10 | « une partie = un fil, un schéma principal d'abord » | PR #58 | ✅ | `docs/AUDIT-2.0.md` : audit fichier par fichier et schéma A à E. |
| 11 | « pas de priorités » | PR #58 (fusionnée) | ✅ | L'audit dit maintenant « Aucune priorité entre les parties ». |

## Par partie (lignes de l'audit)

### A — Pochettes et infos des fichiers (PR #59, fusionnée en 2.7.3.0, et une part dans #60)

| Ligne de l'audit | État |
|---|---|
| Pochette visible dans l'appli, lecteur, widgets, notification | ✅ (#59) — à confirmer sur téléphone |
| Pochette des titres écoutés en ligne | ✅ (#59) |
| Pochette des imports Spotify | ✅ (#59 au téléchargement via Deezer, #61 pour les titres non téléchargés) |
| Pochette Spotify / iTunes HD | 🟡 Deezer seulement (jusqu'à 1000 px dans #60) |
| Titre/artiste corrigés d'après Spotify avant d'écrire | ❌ |
| « Pochettes d'album originales » / « ajouter la pochette de l'album » en lot | 🟡 « Find all missing covers » (#59) ajoute les pochettes manquantes ; ne remplace pas celles déjà présentes par l'originale de l'album |
| « Corriger les albums » sur toute la bibliothèque | ❌ |
| « Synchroniser les paroles » sur toute la bibliothèque | ❌ |
| Album, artiste d'album, année, genre, n° au téléchargement | ✅ (#60, option « Album info ») |
| feat. → artiste, majuscules | ✅ (#60) |
| Raccourcir les noms d'album longs (réglage global) | ❌ |

### B — Formats et moteur de téléchargement (PR #60 et #65, fusionnées en 2.6.0.0 et 2.7.4.0)

Toutes les lignes B de l'audit sont couvertes : formats (MP3 320/256/192/128, AAC 256, FLAC, ALAC, WAV, Opus) et
choix appliqué, silences, durée, extraits de 30 s, son saturé, choix de la meilleure version, sources de secours,
deux versions gardées, numérotation dans l'ordre, dossier par playlist et `.m3u8`, sélecteur de dossier, pause
globale, plusieurs playlists à la fois, conversion de fichiers existants, diagnostic et nettoyage. Vérifié par
recherche dans le code de `main` ; pas encore testé sur téléphone.

### C — Import et playlists dynamiques (PR #61 fusionnée en 2.7.0.0 ; PR #67 ouverte en 2.7.5.0)

| Ligne de l'audit | État |
|---|---|
| Playlists Spotify dans la galerie, à la file ou téléchargeables | ✅ |
| Liens Spotify complets avec pochettes | ✅ avec le compte connecté ; 🟡 sans compte (page publique, ~100 titres) |
| Liste des imports : mettre à jour / oublier | ✅ synchro + resynchro auto après 12 h |
| Radio Spotify (onglet + « Radio du titre ») | 🟡 #67 : « Song radio » et « Artist radio » dans le menu de chaque titre, boîte Radio dans Import, ~50 titres (radio Spotify avec le compte, sinon Deezer) |
| Chaîne YouTube | ✅ (`Importer.channelLists` : ses vidéos et ses playlists, au choix) |
| Fichiers m3u / csv / txt | ✅ (« Open a file », sélecteur Android ; csv Exportify/TuneMyMusic/Soundiiz) |
| Apple Music, SoundCloud | 🟡 #67 (liens de playlists et d'albums) |
| Playlists populaires d'Explorer | 🟡 #67 |
| Recherche dans une catégorie d'Explorer | ❌ pas dans #67 |
| Transfert vers Spotify / YouTube | 🟡 #67 : vers Spotify seulement ; **vers YouTube absent** |

### D — Bibliothèque et listes (PR #63, fusionnée en 2.7.2.0)

| Ligne de l'audit | État |
|---|---|
| Listes intelligentes à règles (toutes les règles de la 1.x, tri, limite) | ✅ `Smart.kt`, `SmartEditor.kt` |
| Mixes « En boucle » et « Mix des favoris » | ✅ |
| Tris (année, genre, écouté récemment, note) | ✅ |
| Réordonner une playlist | ✅ |
| Aller aux autres artistes (jusqu'à 3) | ✅ |

Toutes les lignes D de l'audit sont couvertes. Pas encore testé sur téléphone.

### E — Lecture, son et réglages (PR #64, ouverte en 2.7.3.0)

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

1. **💥 #64 a le même numéro qu'une version déjà publiée** : 2.7.3.0, déjà prise par les pochettes (#59), et
   `main` est en 2.7.4.0. Elle est aussi en conflit avec `main`. Elle doit fusionner `main` et prendre le numéro
   suivant (2.7.5.0 si elle passe avant #67, qui devient alors 2.7.6.0).
2. Les autres conflits signalés plus tôt (pochettes `tdstream://`, même titre dans deux playlists, paroles des
   titres en ligne, file gardée) sont réglés dans `main`.

## Ce qui manque encore

- **Partie A** (aucun fil dessus) : titre et artiste corrigés d'après Spotify avant d'écrire le fichier, pochettes
  Spotify/iTunes HD (Deezer seulement), remplacer les pochettes par l'originale de l'album en lot, « Corriger les
  albums » et « Synchroniser les paroles » sur toute la bibliothèque, réglage global « raccourcir les albums ».
- **Partie C** : recherche dans une catégorie d'Explorer et transfert vers YouTube (absents de #67).
- **Partie E** : #64 à renuméroter et fusionner.
