# Audit de la refonte native — ce qui a été perdu depuis la 1.x

État au 1er décembre 2026. Comparaison, fichier par fichier, entre :

- **Avant la refonte : Tunedrift 1.4.3.0** (commit `5a2e1db`, dernier avant la PR #46). L'appli était une page web
  (`web/index.html`, 3 383 lignes) + un serveur Python embarqué (`server/*.py`) + **MusicFlow intégré**
  (sous-module `musicflow` : `mobile_app.py`, `core/*.py`) qui faisait toute la recherche et le téléchargement
  (yt-dlp + FFmpeg). Les « options cachées » sont les réglages de MusicFlow, appliqués à chaque téléchargement sans
  être visibles dans Tunedrift.
- **Aujourd'hui : Tunedrift 2.5.0.1** (`main`, `5cc73d9`), 100 % Kotlin/Compose, téléchargement par NewPipe
  Extractor, **sans FFmpeg**.

La tentative 2.0.0.0 (PR #42 à #44) a été annulée par la PR #45 ; elle ne contient rien de plus que la 1.4.3.0.

Légende : ✅ présent · 🟡 partiel · ❌ manquant · 💥 cassé · 👻 affiché mais sans effet (réglage mort) · ➕ nouveau
(n'existait pas avant). La colonne « Partie » renvoie au schéma principal en fin de document.

---

## 1. Téléchargement : formats et qualité

| Fonction (1.4.3 / MusicFlow) | Avant | Aujourd'hui | Statut | Partie |
|---|---|---|---|---|
| MP3 320 kbps | `downloads.py` FORMATS, conversion FFmpeg `libmp3lame` | absent | ❌ | B |
| MP3 192 kbps | idem | absent | ❌ | B |
| MP3 128 kbps | idem | absent | ❌ | B |
| FLAC (sans perte, 16 bits/44,1 kHz) | `_convert()` FFmpeg `-c:a flac` | absent | ❌ | B |
| WAV | MusicFlow (`_LOSSLESS_FORMATS`) | absent | ❌ | B |
| Opus 160 kbps | FFmpeg `libopus` | puce « Opus (WebM) » | 👻 | B |
| AAC 256 kbps (M4A) | FFmpeg `aac 256k` | puce « M4A (AAC) » | 👻 | B |
| Le choix du format est appliqué | oui | **non** : `Prefs.dlFormat` n'est lu nulle part, `Online.run()` prend toujours le meilleur M4A de YouTube (≈128 kbps), sinon WebM | 💥 | B |
| Moteur de conversion | FFmpegKit (Android) | aucun (pas de FFmpeg dans `build.gradle`) | ❌ | B |
| Couper les silences au début et à la fin du fichier | `trim_silence`, filtre `audio_check.silence_filter` | absent (seul « Skip silences » à la lecture existe) | ❌ | B |
| Vérifier la durée contre Spotify (signale une mauvaise version) | `check_duration` | absent | ❌ | B |
| Rejeter les extraits de 30 s | `source_info.reject_preview` | absent | ❌ | B |
| Signaler un son saturé ou presque muet | `check_clipping` (`tag_quality.saturation`) | absent | ❌ | B |
| Choix de la meilleure vidéo (pénalités live/cover/remix/sped up, note de fiabilité) | `core/video_choice.py` | `Online.find()` : score simple titre/artiste/durée | 🟡 | B |
| Sources de secours (YouTube Music, SoundCloud) | `core/fallback_sources.py` | autre upload YouTube seulement | 🟡 | B |
| Plusieurs versions d'un titre (garder les deux) | MusicFlow `versionGroups` | absent | ❌ | B |
| Ne pas retélécharger ce qui est déjà là | `identity.py` (clés titre/artiste/vidéo/ISRC) | comparaison titre + 1er artiste | 🟡 | B |
| Téléchargements simultanés | 1 à 3 (Tunedrift), 1 à 6 (MusicFlow) | 1 à 4 | ✅ | — |
| Playlists téléchargées en même temps | 1 à 3 | file unique | 🟡 | B |
| Dossier racine choisi avec le sélecteur Android | `pickFolder` | texte libre « Music/Tunedrift » | 🟡 | B |
| Un dossier par playlist | `subfolders` | absent (tout dans un seul dossier) | ❌ | B |
| Écrire la playlist en `.m3u8` (vue par Samsung Music…) | `m3u` | absent | ❌ | B |
| Pause / reprise / tout arrêter / réessayer les échecs / vider | `dl/control` | stop, retry, clear, remove ; **pas de pause globale** | 🟡 | B |
| Téléchargements qui continuent appli fermée | service + notification | `WorkService` | ✅ | — |
| Version Google Play sans téléchargement | `store == play` | `Td.isPlay` | ✅ | — |

## 2. Informations écrites dans le fichier (tags, pochette, paroles)

| Fonction | Avant | Aujourd'hui | Statut | Partie |
|---|---|---|---|---|
| Titre/artiste corrigés d'après Spotify avant d'écrire | `run_download` → `spotify_client.search_track` / bot | titre/artiste de la source tels quels | ❌ | A |
| **Pochette** : Spotify, sinon HD iTunes/Deezer | `cover_source = spotify` | `song.cover` sinon **miniature YouTube** (souvent 16:9 avec bandes, petite) | 💥 | A |
| Pochette « toujours la plus grande (1000 px) » | `cover_source = hd` | absent | ❌ | A |
| Pochette pour les imports Spotify | couverture de chaque titre (`track-covers`) | **aucune** : `Importer.spotify()` ne lit pas l'image → miniature YouTube | 💥 | A |
| Pochette visible dans l'appli (liste, lecteur, widgets) | oui | signalé cassé par Sami (« on ne peut pas avoir d'image ») | 💥 | A |
| Bouton « Pochettes d'album originales » (toute la bibliothèque) | `album_fix.py covers_only` | absent (seulement album par album) | ❌ | A |
| « Ajouter la pochette de l'album aux titres qui n'en ont pas » | `albCover` | absent en lot | ❌ | A |
| Album, genre, n° de piste, année au téléchargement | `album_info` (iTunes/Deezer) | seulement l'album s'il vient de la source ; complété **une seule fois** par la réparation 2.4.0.4 | 🟡 | A |
| Artiste de l'album | oui | non au téléchargement | ❌ | A |
| Playlists : numéroter dans l'ordre (album = nom de la playlist) | `position`, `tracks_index` | absent ; l'ordre de la playlist devient l'ordre de fin des téléchargements | ❌ | B |
| Déplacer « (feat. X) » du titre vers l'artiste | `feat_to_artist` | absent | ❌ | A |
| Corriger les titres en MAJUSCULES/minuscules | `fix_case` | absent | ❌ | A |
| Raccourcir les noms d'album longs | réglage global `albShort` | bouton par titre/album | 🟡 | A |
| Paroles intégrées au fichier | `lyrics` | `dlLyrics` | ✅ | — |
| Fichier `.lrc` à côté | `lyrics_file` | écrit si accès à tous les fichiers | 🟡 | A |
| « Corriger les albums » sur toute la bibliothèque (+ arrêter, progression) | `album_fix.py` | absent (seulement « Fix the album online » par album) | ❌ | A |
| « Synchroniser les paroles » sur toute la bibliothèque (+ arrêter, progression) | `lyrics_sync.py` | « Check all lyrics again » (oublie et recherche à la lecture) | 🟡 | A |
| Retag d'un fichier existant (cover forcée, paroles) | `library.retag` | éditeur titre par titre | 🟡 | A |
| Convertir/réduire des fichiers existants (`shrink`) | MusicFlow `/api/shrink` | absent | ❌ | B |

## 3. Import et playlists

| Fonction | Avant | Aujourd'hui | Statut | Partie |
|---|---|---|---|---|
| Lien Spotify / Deezer / YouTube / YouTube Music | oui | oui | ✅ | — |
| Lien Apple Music, SoundCloud | `other_links.py` | absent | ❌ | C |
| Lien Spotify : toutes les pistes | API + lecture continue | page « embed » (≈100 titres max, sans pochettes) | 🟡 | C |
| Compte Spotify : mes playlists + Titres likés | `SpotifyBot.kt` | `SpotifyAccount.kt` | ✅ | — |
| Playlists Spotify gardées sur le téléphone, relues en arrière-plan (ouverture immédiate) | 1.1.2.1 | relues à chaque fois | 🟡 | C |
| Aperçu d'une playlist avec pochettes avant import | oui | liste sans pochettes | 🟡 | C |
| **Radio Spotify** (titre ou artiste, ~50 titres) | onglet Radio + `mf/spotify-radio` | absent | ❌ | C |
| « Radio du titre » dans le menu d'un titre | oui | absent | ❌ | C |
| Chaîne YouTube : ses playlists publiques | onglet YouTube | absent | ❌ | C |
| Fichier `.m3u`, `.m3u8`, `.csv` (Exportify), `.txt` | sélecteur de fichier | coller du texte seulement | 🟡 | C |
| Depuis l'ordinateur (run_lan) | oui | `PcLink` | ✅ | — |
| Liste des playlists importées : mettre à jour (nouveaux titres), ouvrir, oublier | `imp-box` | ré-importer le même lien met à jour, **pas de liste** | 🟡 | C |
| « X déjà sur l'appareil · Y à télécharger » avant de lancer | oui | oui (aperçu) | ✅ | — |
| Écouter une playlist Spotify sans télécharger, dans la galerie (playlists dynamiques) | non | non | ➕ demandé | C |
| Transférer une playlist vers Spotify/YouTube (comptes) | MusicFlow Transfer | absent | ❌ | C |
| Listes intelligentes à règles (titre, artiste, genre, dossier, format, année, durée, étoiles, écoutes, dernière écoute, ajout, favori ; tri ; limite) | `smartEditor` | absent (seulement des listes fixes) | ❌ | D |
| Mixes : Les plus écoutés, En boucle (2 semaines), Ajoutés récemment, À redécouvrir, Jamais écoutés, Mieux notés, Mix des favoris | `MIXES` | Most played, Recently added, Never played, Best rated, Forgotten gems, Added this month ; **pas** En boucle ni Mix des favoris | 🟡 | D |
| Créer, renommer, supprimer une playlist ; retirer un titre | oui | oui | ✅ | — |
| Réordonner les titres d'une playlist | non vérifié avant | absent | ❌ | D |

## 4. Bibliothèque et navigation

| Fonction | Avant | Aujourd'hui | Statut | Partie |
|---|---|---|---|---|
| Titres, Albums, Artistes, Genres, Dossiers, Favoris | oui | oui | ✅ | — |
| Tri : titre, artiste, album, ajout, durée… | `sortedSongs` | titre, artiste, ajout, durée | 🟡 | D |
| Historique d'écoute | oui | « Played lately » | ✅ | — |
| Statistiques | oui | oui (+ récap) | ✅ | — |
| Doublons (trouver et supprimer) | oui | oui | ✅ | — |
| Notes 1 à 5 étoiles | oui | oui | ✅ | — |
| Modifier les infos d'un ou plusieurs titres | oui | oui | ✅ | — |
| Détails du fichier | oui | oui | ✅ | — |
| Supprimer de l'appareil | oui | oui | ✅ | — |
| Aller à l'artiste (jusqu'à 3 artistes) | oui | artiste principal seulement | 🟡 | D |
| Aller à l'album / au dossier | oui | oui | ✅ | — |
| Dossiers de musique choisis | ajout par chemin | cases à cocher | ✅ | — |
| Nouveaux titres ajoutés tout seuls (scan auto) | 1.2.3.0 | `scanNow` | ✅ | — |
| Recherche locale + en ligne (titres, artistes) | oui | oui | ✅ | — |
| Explorer : populaires, genres | oui | oui | ✅ | — |
| Explorer : **playlists populaires** | `discover.popular_playlists` | absent | ❌ | C |
| Recherche dans une catégorie d'Explorer | oui | absent | ❌ | C |
| Page artiste en ligne, albums, suivre, nouveautés, Découvrir | oui | oui | ✅ | — |
| Titre du jour | oui | oui | ✅ | — |
| Écouter un titre en ligne sans le télécharger | 1.4.1.0 | 2.5.0.0 | ✅ | — |

## 5. Lecture et son

| Fonction | Avant | Aujourd'hui | Statut | Partie |
|---|---|---|---|---|
| Lire ensuite / ajouter à la file / file d'attente | oui | oui | ✅ | — |
| Aléatoire / répétition | oui | oui | ✅ | — |
| Minuterie de sommeil (dont fin du titre) | oui | oui | ✅ | — |
| Fondu enchaîné (crossfade) | `FX.xfade` | `Prefs.crossfadeSec` existe mais **jamais utilisé**, aucun réglage | ❌ | E |
| Vitesse | oui | oui | ✅ | — |
| Tonalité (demi-tons) | `FX.tone` | absent (seulement dans le mode DJ) | ❌ | E |
| Égaliseur et préréglages | oui | oui (10 bandes + basses) | ✅ | — |
| Même volume pour tous les titres | `FX.level` | `Prefs.replayGain` existe mais **jamais utilisé** | ❌ | E |
| Karaoké (voix baissée) | oui | oui | ✅ | — |
| Couper le son (mute) | bouton | absent | ❌ | E |
| Paroles synchronisées, plein écran, correction | oui | oui (+ mot à mot, décalage) | ✅ | — |
| Mode voiture | oui | oui | ✅ | — |
| Android Auto, écran verrouillé, notification | oui | oui | ✅ | — |
| Gestes : double tap sur la pochette = paroles, un tap = titre suivant, glisser vers le bas = fermer | oui | glisser gauche/droite seulement | 🟡 | E |
| Widgets (5 avant) | oui | 9 widgets | ✅ ➕ | — |
| Reprise sur casque branché | — | `Prefs.resumeOnHeadset` jamais utilisé | 👻 | E |

## 6. Apparence, réglages, maintenance

| Fonction | Avant | Aujourd'hui | Statut | Partie |
|---|---|---|---|---|
| Thèmes | oui | styles + palettes | ✅ | — |
| Économie de batterie | oui | oui | ✅ | — |
| **Taille du texte** (petit → très grand) | `setTextSize` | absent (seulement la taille des paroles) | ❌ | E |
| Mises à jour : vérifier, installer | oui | oui | ✅ | — |
| Mises à jour : désactiver la vérification automatique | case à cocher | absent (toujours vérifiées) | ❌ | E |
| Nouveautés après une mise à jour | oui | oui | ✅ | — |
| Stockage, sauvegarde et restauration | oui | oui | ✅ | — |
| Accès à tous les fichiers | oui | oui | ✅ | — |
| Diagnostic de connexion / nettoyage des fichiers partiels | MusicFlow `diagnostic`, `clean` | absent | ❌ | B |
| Mode DJ, boucles A-B, widgets paroles/récents/playlists | — | oui | ➕ | — |

---

## Bilan

- **Téléchargement : le plus gros trou.** Les 7 formats de la 1.x ont disparu ; les 2 puces affichées ne font rien.
  Toutes les options de MusicFlow (silences, durée, saturation, feat., casse, numérotation, source de pochette,
  infos d'album) manquent. Cause racine : plus de FFmpeg ni de MusicFlow dans l'appli native.
- **Pochettes : cassées à la source.** Les imports Spotify n'ont aucune pochette, les autres prennent la miniature
  YouTube ; plus de recherche Spotify/iTunes/Deezer HD au téléchargement, plus de correction en lot.
- **Import : la moitié des sources manque** (Radio Spotify, chaîne YouTube, fichiers, Apple Music, SoundCloud,
  liste des imports à mettre à jour).
- **Réglages morts dans le code** : `dlFormat`, `crossfadeSec`, `replayGain`, `resumeOnHeadset`.
- Compte : 39 ❌ manquants, 4 💥 cassés, 3 👻 sans effet, 20 🟡 partiels, 41 ✅ présents.

## Schéma principal de la refonte (une partie = un fil de travail)

Chaque partie a son propre fil, son propre thème, et s'arrête au-delà de 5 heures d'échanges (on en ouvre un
nouveau). Aucune priorité entre les parties : chacune avance en parallèle sur son propre thème. Les bugs signalés
vont dans la partie concernée.

| Partie | Thème | Contenu (lignes de cet audit) | Dépend de |
|---|---|---|---|
| **A** | Pochettes et infos des fichiers | pochettes Spotify/iTunes/Deezer HD, pochettes des imports Spotify, affichage dans l'appli, correction d'albums et pochettes originales en lot, synchro des paroles en lot, feat./casse, artiste d'album, année/genre/n° au téléchargement | — |
| **B** | Formats et moteur de téléchargement | FFmpeg (MP3 128/192/320, FLAC, WAV, Opus 160, AAC 256) et réglage réellement appliqué, silences, durée, extraits, saturation, choix de la vidéo, sources de secours, numérotation des playlists, un dossier par playlist, `.m3u8`, sélecteur de dossier, pause globale, conversion de fichiers existants, diagnostic | — |
| **C** | Import et playlists dynamiques | Radio Spotify (onglet + menu d'un titre), chaîne YouTube, fichiers m3u/csv/txt, Apple Music/SoundCloud, liens Spotify complets avec pochettes, liste des imports (mettre à jour/oublier), **playlists Spotify dans la galerie, écoutables à la file ou téléchargeables** (nouveau), playlists populaires d'Explorer, transfert vers Spotify/YouTube | A (pochettes), B (téléchargement) |
| **D** | Bibliothèque et listes | listes intelligentes à règles, mixes manquants, tris, réordonner une playlist, aller aux autres artistes | — |
| **E** | Lecture, son et réglages | fondu enchaîné, tonalité, même volume, mute, gestes, taille du texte, option des mises à jour, nettoyage des réglages morts | — |

Numérotation : A, B et C ensemble changent le téléchargement en profondeur → **2.6.0.0** (b) ; D et E → c ; les
corrections ponctuelles → d.
