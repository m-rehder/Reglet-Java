# Veröffentlichung bei Maven Central

Der Build ist vorbereitet: Das Profil `release` im Parent-POM hängt Quell- und Javadoc-JARs an, signiert jede Datei mit
GPG und lädt das Paket mit dem `central-publishing-maven-plugin` zum Central Portal hoch. Ohne `-P release` bleibt der
Build wie bisher (offline, unsigniert). Probelauf ohne Signatur und Upload:

```
mvn -P release verify -DskipTests -Dgpg.skip
```

Einmalig zu erledigen sind die Schritte 1 bis 4; danach ist jede Veröffentlichung Schritt 5 und 6.

## 1. Konto im Central Portal

1. <https://central.sonatype.com> öffnen, oben rechts **Sign In**, ein Konto anlegen (E-Mail und Passwort oder ein
   bestehendes Google-/GitHub-Konto).
2. Die Bestätigungs-E-Mail anklicken.

## 2. Namensraum `com.maganati` per DNS bestätigen

Maven Central gibt eine groupId nur heraus, wenn man die Domain dahinter besitzt. Für `com.maganati` ist das
`maganati.com`.

1. Im Portal: Profilmenü oben rechts → **View Namespaces** → **Register New Namespace**, `com.maganati` eintragen.
2. Das Portal zeigt einen **Verification Key** (eine kurze Zeichenfolge). Kopieren.
3. Bei manitu.de anmelden (Kundenmenü) → Domain `maganati.com` → **DNS-Einstellungen** (bzw. „Nameserver/DNS“) →
   neuen Eintrag anlegen:
   - Typ: `TXT`
   - Name/Host: leer bzw. `@` (die Domain selbst, nicht `www`)
   - Wert: der Verification Key aus dem Portal
   Der vorhandene SPF-Eintrag (`v=spf1 … manitu.net -all`) bleibt unverändert daneben stehen.
4. Ein paar Minuten warten. Prüfen lässt es sich im Terminal mit `dig +short TXT maganati.com`: dort muss der Key
   neben dem SPF-Eintrag erscheinen.
5. Im Portal beim Namensraum **Verify Namespace** drücken. Der Status wechselt auf **Verified**. Danach darf der
   TXT-Eintrag wieder gelöscht werden.

## 3. Zugangstoken für Maven

1. Im Portal: Profilmenü → **View Account** → **Generate User Token**. Es erscheinen ein Benutzername und ein Passwort
   (beides Token, nicht das Login).
2. Datei `~/.m2/settings.xml` anlegen (sie gehört nicht ins Repo):

   ```xml
   <settings>
     <servers>
       <server>
         <id>central</id>
         <username>TOKEN-BENUTZERNAME</username>
         <password>TOKEN-PASSWORT</password>
       </server>
     </servers>
   </settings>
   ```

3. Das Token zusätzlich im Schlüsselbund ablegen (z. B. „Maven Central Token (maganati)“), damit es sich ersetzen lässt.

## 4. GPG-Schlüssel zum Signieren

Maven Central verlangt zu jeder Datei eine Signatur. `gpg` ist installiert (`/opt/homebrew/bin/gpg`).

1. Schlüssel erzeugen: `gpg --full-generate-key` → Art **ECC (sign and encrypt)** bzw. Standard, Kurve **Curve 25519**,
   Gültigkeit z. B. `3y`, Name `Maik Rehder`, die E-Mail, die öffentlich am Schlüssel stehen soll, eine Passphrase.
2. Die Schlüssel-ID anzeigen: `gpg --list-secret-keys --keyid-format long` (die Zeichenfolge nach `ed25519/`).
3. Den öffentlichen Schlüssel veröffentlichen, damit Central die Signaturen prüfen kann:
   `gpg --keyserver keyserver.ubuntu.com --send-keys <SCHLÜSSEL-ID>` und
   `gpg --keyserver keys.openpgp.org --send-keys <SCHLÜSSEL-ID>` (dort per E-Mail-Link bestätigen).
4. Die Passphrase fragt `gpg` beim Signieren ab (macOS: `brew install pinentry-mac` für ein Eingabefenster). Passphrase
   und ein Export des privaten Schlüssels (`gpg --export-secret-keys --armor <ID>`) gehören in den Schlüsselbund bzw. ein
   sicheres Backup, nicht ins Repo und nicht in den Vault.

## 5. Version setzen

Central nimmt keine `-SNAPSHOT`-Versionen als Release. In allen zwölf `pom.xml` (Parent und elf Module) die Version ändern:

```
mvn versions:set -DnewVersion=0.1.0 -DgenerateBackupPoms=false
```

Danach committen und taggen (`git tag v0.1.0`).

## 6. Hochladen und freigeben

```
mvn -P release deploy
```

Der Build signiert alles und lädt das Bündel hoch. Weil `autoPublish` aus ist, wartet es im Portal unter
**Deployments** im Zustand **Validated**: dort prüfen (elf Module, je mit `.jar`, `-sources.jar`,
`-javadoc.jar`, `.pom` und `.asc`-Signaturen, dazu das Parent-POM) und **Publish** drücken. Nach etwa 15–30 Minuten ist es auf Maven Central, die
Suche auf <https://central.sonatype.com> zeigt es oft erst später.

Danach die Version wieder auf den nächsten Stand setzen (`0.2.0-SNAPSHOT`).

## Offen vor der ersten Veröffentlichung

- **SCM-Angabe:** Central verlangt im POM ein `<scm>` mit der öffentlichen Adresse des Quellcodes (im Parent-POM als
  Kommentar `SCM_URL` markiert). Das Repo hat noch keinen öffentlichen Ort.
