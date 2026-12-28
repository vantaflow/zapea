// Écrit pour de vieux téléphones : pas de syntaxe récente, rien d'extérieur.
(function () {
  'use strict';
  var MESSAGES = ['envoi', 'reussi', 'code', 'ferme', 'champs', 'fichier', 'recu', 'perdu'];
  var USAGE = document.body.dataset.usage;
  var CHAMPS = { M3U: ['adresse'], XTREAM: ['serveur', 'utilisateur', 'code'], FICHIER: [] };

  function element(id) { return document.getElementById(id); }

  function montrer(nom) {
    for (var i = 0; i < MESSAGES.length; i++) element('m-' + MESSAGES[i]).hidden = MESSAGES[i] !== nom;
    element('bouton').disabled = nom === 'envoi' || nom === 'reussi' || nom === 'recu';
  }

  function typeChoisi() {
    if (USAGE !== 'LISTE') return USAGE === 'RESTAURER' ? 'FICHIER' : 'AUCUN';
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
    if (requete.upload && chemin !== '/liste') {
      requete.upload.onprogress = function (e) {
        if (e.lengthComputable) element('avancement').textContent = Math.floor(e.loaded * 100 / e.total) + ' %';
      };
    }
    if (chemin === '/sauvegarde') requete.responseType = 'blob';
    requete.onload = function () { suite(requete.status, requete.response); };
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
    } else if (chemin === '/fichier' || chemin === '/restaurer') {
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
      var chemin = USAGE === 'RESTAURER' ? '/restaurer' : '/fichier';
      poster(chemin, 'application/octet-stream', fichier, function (fin) { conclure(fin, chemin); });
    });
  }

  function deuxChiffres(n) { return (n < 10 ? '0' : '') + n; }

  function nomDuFichier() {
    var jour = new Date();
    var date = [jour.getFullYear(), deuxChiffres(jour.getMonth() + 1), deuxChiffres(jour.getDate())];
    return 'zapea-' + date.join('-') + '.zapea';
  }

  function recevoir() {
    montrer('envoi');
    poster('/sauvegarde', null, null, function (etat, contenu) {
      if (etat === 200 && contenu && contenu.size > 0) {
        // Un lien à toucher : certains téléphones refusent un enregistrement automatique.
        var lien = element('enregistrer');
        lien.href = window.URL.createObjectURL(contenu);
        lien.setAttribute('download', nomDuFichier());
        lien.hidden = false;
        element('code-tele').value = '';
        montrer('recu');
      } else if (etat === 403) {
        montrer('code');
      } else if (etat === 410) {
        montrer('ferme');
      } else {
        montrer('perdu');
      }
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
    if (type === 'AUCUN') recevoir(); else if (type === 'FICHIER') envoyerFichier(); else envoyerChamps(type);
    return false;
  };
  var choix = document.getElementsByName('type');
  for (var i = 0; i < choix.length; i++) choix[i].onchange = changerType;

  var parties = document.querySelectorAll('[data-pour]');
  for (var j = 0; j < parties.length; j++) {
    parties[j].hidden = parties[j].dataset.pour.split(' ').indexOf(USAGE) < 0;
  }

  // Le code du lien scanné n'est jamais envoyé avec l'adresse, et ne reste pas affiché.
  var code = location.hash.replace('#', '');
  if (/^\d{6}$/.test(code)) element('code-tele').value = code;
  if (window.history && history.replaceState) history.replaceState(null, '', '/');
  changerType();
}());
