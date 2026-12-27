// Écrit pour de vieux téléphones : pas de syntaxe récente, rien d'extérieur.
(function () {
  'use strict';
  var MESSAGES = ['envoi', 'reussi', 'code', 'ferme', 'champs', 'fichier'];
  var CHAMPS = { M3U: ['adresse'], XTREAM: ['serveur', 'utilisateur', 'code'], FICHIER: [] };

  function element(id) { return document.getElementById(id); }

  function montrer(nom) {
    for (var i = 0; i < MESSAGES.length; i++) element('m-' + MESSAGES[i]).hidden = MESSAGES[i] !== nom;
    element('bouton').disabled = nom === 'envoi' || nom === 'reussi';
  }

  function typeChoisi() {
    var choix = document.getElementsByName('type');
    for (var i = 0; i < choix.length; i++) if (choix[i].checked) return choix[i].value;
    return 'M3U';
  }

  function changerType() {
    var type = typeChoisi();
    for (var nom in CHAMPS) if (CHAMPS.hasOwnProperty(nom)) element('pour-' + nom).hidden = nom !== type;
  }

  function poster(chemin, genre, corps, suite) {
    var requete = new XMLHttpRequest();
    requete.open('POST', chemin);
    requete.setRequestHeader('X-Code', element('code-tele').value.replace(/\s/g, ''));
    if (genre) requete.setRequestHeader('Content-Type', genre);
    if (requete.upload && chemin === '/fichier') {
      requete.upload.onprogress = function (e) {
        if (e.lengthComputable) element('avancement').textContent = Math.floor(e.loaded * 100 / e.total) + ' %';
      };
    }
    requete.onload = function () { suite(requete.status); };
    requete.onerror = function () { suite(0); };
    requete.send(corps);
  }

  function conclure(etat, chemin) {
    if (etat === 200) {
      var tous = ['adresse', 'serveur', 'utilisateur', 'code', 'code-tele', 'fichier'];
      for (var i = 0; i < tous.length; i++) element(tous[i]).value = '';
      montrer('reussi');
    } else if (etat === 403) {
      montrer('code');
    } else if (chemin === '/fichier') {
      montrer('fichier');
    } else if (etat === 422) {
      montrer('champs');
    } else {
      montrer('ferme');
    }
  }

  function envoyerFichier() {
    var fichier = element('fichier').files[0];
    if (!fichier) { montrer('champs'); return; }
    montrer('envoi');
    // Le code est vérifié avant : un gros envoi refusé perdrait la réponse.
    poster('/code', null, null, function (etat) {
      if (etat !== 200) { conclure(etat, '/code'); return; }
      poster('/fichier', 'application/octet-stream', fichier, function (fin) { conclure(fin, '/fichier'); });
    });
  }

  function envoyerChamps(type) {
    var corps = 'type=' + type;
    for (var i = 0; i < CHAMPS[type].length; i++) {
      var valeur = element(CHAMPS[type][i]).value;
      if (!valeur.replace(/\s/g, '')) { montrer('champs'); return; }
      corps += '&' + CHAMPS[type][i] + '=' + encodeURIComponent(valeur);
    }
    montrer('envoi');
    poster('/liste', 'application/x-www-form-urlencoded', corps, function (etat) { conclure(etat, '/liste'); });
  }

  element('envoi').onsubmit = function (e) {
    e.preventDefault();
    var type = typeChoisi();
    if (type === 'FICHIER') envoyerFichier(); else envoyerChamps(type);
    return false;
  };
  var choix = document.getElementsByName('type');
  for (var i = 0; i < choix.length; i++) choix[i].onchange = changerType;

  // Le code du lien scanné n'est jamais envoyé avec l'adresse, et ne reste pas affiché.
  var code = location.hash.replace('#', '');
  if (/^\d{6}$/.test(code)) element('code-tele').value = code;
  if (window.history && history.replaceState) history.replaceState(null, '', '/');
  changerType();
}());
