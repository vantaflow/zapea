// Fabrique coeur/src/test/resources/temoin-v1.zapea, sans le code de Zapéa : il prouve que le format écrit
// dans ce fichier est bien celui que l'application relit, et que les versions futures le reliront encore.
// Usage : node outils/fabriquer_temoin.mjs <fichier à écrire>. Toutes les données sont inventées.
import { createCipheriv, createHash, pbkdf2Sync } from 'node:crypto';
import { writeFileSync } from 'node:fs';
import { deflateSync } from 'node:zlib';

const BLOC = 65536;
const ITERATIONS = 100000;
const secret = Buffer.from('mot de passe é'.normalize('NFC'), 'utf8');
const sel = Buffer.from(Array.from({ length: 16 }, (_, i) => i));

const lignes = [
  { g: 'debut', quand: 1700000000000 },
  { g: 'empreintes', cle: '0123456789abcdef'.repeat(4) },
  { g: 'reglage', cle: 'langue', valeur: 'fr' },
  { g: 'code', empreinte: 'empreinte-inventee' },
  { g: 'liste', nom: 'Compte', type: 'XTREAM', acces: ['XTREAM', 'http://x.invalid', 'moi', 'inventé'].join('\0'), active: true },
  { g: 'marque', genre: 'VERROU', cle: 'x:7', empreinte: '' },
  { g: 'liste', nom: 'Fichier 📺', type: 'FICHIER', acces: 'FICHIER', active: false, guides: ['http://x.invalid/g'], ignorees: 2 },
];
// Assez de chaînes au nom imprévisible pour remplir plusieurs blocs, même compressées.
for (let n = 1; n <= 3000; n++) {
  const nom = createHash('sha256').update(String(n)).digest('hex');
  lignes.push({ g: 'chaine', nom, groupe: 'Été', cle: `m:${n}`, empreinte: `e${n}`, adresse: `http://x.invalid/${n}`, numero: n });
}
lignes.push(
  { g: 'inconnu', futur: [1, { a: null }] },
  { g: 'guide', adresse: 'http://x.invalid/guide.xml', futur: true },
  { g: 'fin', lignes: lignes.length + 3 },
);

const enTete = Buffer.alloc(30);
enTete.write('ZAPEASAV', 0, 'latin1');
enTete.writeUInt16BE(1, 8);
enTete.writeUInt32BE(ITERATIONS, 10);
sel.copy(enTete, 14);

const cle = pbkdf2Sync(secret, sel, ITERATIONS, 32, 'sha256');
const clair = deflateSync(Buffer.from(lignes.map((l) => `${JSON.stringify(l)}\n`).join(''), 'utf8'));
const blocs = [enTete];
for (let numero = 0; numero === 0 || numero * BLOC < clair.length; numero++) {
  const nonce = Buffer.alloc(12);
  nonce.writeUInt32BE(numero, 7);
  nonce[11] = (numero + 1) * BLOC >= clair.length ? 1 : 0;
  const moteur = createCipheriv('aes-256-gcm', cle, nonce);
  moteur.setAAD(enTete);
  blocs.push(moteur.update(clair.subarray(numero * BLOC, (numero + 1) * BLOC)), moteur.final(), moteur.getAuthTag());
}
writeFileSync(process.argv[2], Buffer.concat(blocs));
