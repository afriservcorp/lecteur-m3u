# NEZEKO IPTv pour Fire TV

Lit une adresse M3U (HLS, MPEG-TS, DASH, MP4). Fire OS uniquement : les modèles sous Vega OS n'acceptent pas les APK.

## Obtenir l'APK sans rien installer
1. Créez un dépôt GitHub **public** et importez-y `lecteur-m3u.zip` tel quel.
2. « Add file > Create new file », nommez-le `.github/workflows/build.yml` et collez le contenu de `build.yml`.
3. Attendez la fin de l'onglet Actions. L'APK est ici :
   `https://github.com/VOTRE_NOM/VOTRE_DEPOT/releases/latest/download/lecteur-m3u.apk`

Ou ouvrez le dossier dans Android Studio et lancez l'application.

## Installer sur la Fire TV
Activez les options développeur, autorisez l'application Downloader à installer des applications inconnues,
puis saisissez l'adresse de l'APK dans Downloader.

## Télécommande
- Onglets Direct, Films et Séries. Une série ouvre la liste de ses épisodes.
- Liste : OK pour regarder, OK maintenu pour ajouter ou retirer des favoris, Retour vers les catégories.
- Bouton « Tri » : date d'ajout, date de sortie, note ou titre, mémorisé par onglet.
- Lecture : OK affiche la barre de commandes (pause, avance, épisode, sous-titres, audio, image, vitesse). Gauche/Droite avance ou recule. Haut/Bas change de chaîne en direct. Retour masque la barre.

## À savoir
- `app/perso.jks` est une clé de signature personnelle, livrée dans le projet. Pour une diffusion publique, remplacez-la.
- Ne mettez jamais votre adresse M3U dans le dépôt : elle contient souvent vos identifiants.
- Reprise : la position est enregistrée toutes les 10 secondes. « Reprendre » sur l'accueil et catégorie « En cours » dans Films et Séries.
- Volume : amplification de 125 à 300 % avec limiteur, mémorisée.
- Infos : diagnostic des saccades (réseau, appareil, écran) et adaptation de l'écran à la cadence du film.
