# Publishing to Maven Central

The build is prepared: the `release` profile in the parent POM attaches source and Javadoc JARs, signs every file with
GPG and uploads the bundle to the Central Portal with the `central-publishing-maven-plugin`. Without `-P release` the
build stays as before (offline, unsigned). Dry run without signing and upload:

```
mvn -P release verify -DskipTests -Dgpg.skip
```

Steps 1 to 4 are needed once; after that every release is steps 5 and 6.

## 1. Account in the Central Portal

1. Open <https://central.sonatype.com>, click **Sign In** at the top right, create an account (email and password or an
   existing Google/GitHub account).
2. Click the link in the confirmation email.

## 2. Confirm the namespace `com.maganati` via DNS

Maven Central only grants a groupId if you own the domain behind it. For `com.maganati` that is
`maganati.com`.

1. In the portal: profile menu at the top right → **View Namespaces** → **Register New Namespace**, enter `com.maganati`.
2. The portal shows a **Verification Key** (a short string). Copy it.
3. Log in at manitu.de (customer menu) → domain `maganati.com` → **DNS-Einstellungen** (or "Nameserver/DNS") →
   create a new record:
   - Type: `TXT`
   - Name/host: empty or `@` (the domain itself, not `www`)
   - Value: the Verification Key from the portal
   The existing SPF record (`v=spf1 … manitu.net -all`) stays unchanged next to it.
4. Wait a few minutes. You can check it in the terminal with `dig +short TXT maganati.com`: the key must appear
   next to the SPF record.
5. In the portal, press **Verify Namespace** on the namespace. The status changes to **Verified**. After that the
   TXT record may be deleted again.

## 3. Access token for Maven

1. In the portal: profile menu → **View Account** → **Generate User Token**. A user name and a password appear
   (both are the token, not the login).
2. Create the file `~/.m2/settings.xml` (it does not belong in the repo):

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

3. Also store the token in the keychain (e.g. "Maven Central Token (maganati)"), so that it can be replaced.

## 4. GPG key for signing

Maven Central requires a signature for every file. `gpg` is installed (`/opt/homebrew/bin/gpg`).

1. Create a key: `gpg --full-generate-key` → kind **ECC (sign and encrypt)** or the default, curve **Curve 25519**,
   validity e.g. `3y`, name `Maik Rehder`, the email that should appear publicly on the key, a passphrase.
2. Show the key ID: `gpg --list-secret-keys --keyid-format long` (the string after `ed25519/`).
3. Publish the public key so that Central can verify the signatures:
   `gpg --keyserver keyserver.ubuntu.com --send-keys <SCHLÜSSEL-ID>` and
   `gpg --keyserver keys.openpgp.org --send-keys <SCHLÜSSEL-ID>` (confirm there via the email link).
4. `gpg` asks for the passphrase when signing (macOS: `brew install pinentry-mac` for an input window). The passphrase
   and an export of the private key (`gpg --export-secret-keys --armor <ID>`) belong in the keychain or a
   secure backup, not in the repo and not in the vault.

## 5. Set the version

Central does not accept `-SNAPSHOT` versions as a release. Change the version in all 15 `pom.xml` files (parent and 14 modules; `reglet-compat` and `reglet-examples` are not uploaded):

```
mvn versions:set -DnewVersion=0.1.0 -DgenerateBackupPoms=false
```

Then commit and tag (`git tag v0.1.0`).

## 6. Upload and publish

```
mvn -P release deploy
```

The build signs everything and uploads the bundle. Because `autoPublish` is off, it waits in the portal under
**Deployments** in the state **Validated**: check it there (twelve modules, each with `.jar`, `-sources.jar`,
`-javadoc.jar`, `.pom` and `.asc` signatures, plus the parent POM) and press **Publish**. After about 15–30 minutes it is on Maven Central; the
search on <https://central.sonatype.com> often shows it only later.

Then set the version to the next one again (`0.2.0-SNAPSHOT`).
