# Guia de Release, Debug de Distribuição e Assinatura — Peregrinus

Este guia descreve a separação entre os fluxos de publicação e verificação do **Peregrinus**, como configurar as assinaturas Android e os comandos prontos para gerar, baixar e instalar cada variante.

> **Nenhuma chave, secret ou release é criada automaticamente pelo repositório ou por agentes.** A geração das keystores, o cadastro dos secrets no GitHub, o corte de tag e o disparo dos workflows são etapas manuais do mantenedor.

---

## 1. Mapa das 3 Variantes / Saídas de APK

O repositório possui **3 saídas distintas**, cada uma com finalidade, chave e canal próprios:

| Variante | Workflow / Gatilho | Canal e Retenção | `applicationId` | Nome no Launcher | Assinatura | Finalidade Principal |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Produção (Release Oficial)** | [android-release.yml](../.github/workflows/android-release.yml)<br>Tag SemVer `vX.Y.Z*` | **GitHub Releases** (`/releases/latest`, permanente)<br>`peregrinus-<tag>.apk` + `.sha256` | `org.peregrinus.app` | **Peregrinus** | Keystore persistente de produção (`KEYSTORE_*`) | Uso diário real do usuário (R8 + shrink, não debuggable). |
| **Debug de Distribuição (Sob Demanda)** | [android-debug-dist.yml](../.github/workflows/android-debug-dist.yml)<br>Manual (`workflow_dispatch`, sem tag) | **Actions → Artifact** `peregrinus-debug-dist-apk` (30 dias)<br>`peregrinus-debug-YYYYMMDD-<sha>.apk` + `.sha256` | `org.peregrinus.app.debug` | **Peregrinus (Debug)** | Keystore persistente exclusiva (`DEBUG_KEYSTORE_*`) | Verificação pontual de fases grandes do projeto por agentes ou pelo usuário, lado a lado com dados isolados e update in-place contínuo. |
| **Debug Efêmero de PR (CI)** | [android-ci.yml](../.github/workflows/android-ci.yml)<br>Automático em PRs para `main` | **Actions → Artifact** `peregrinus-debug-apk` (7 dias)<br>`app-debug-unsigned.apk` | `org.peregrinus.app.debug` | **Peregrinus (Debug)** | **Sem assinatura** (sem secrets; `signingConfig = null`) | Inspeção rápida de um PR sem exigir secrets. **Não** atualiza in-place o Debug de Distribuição (assinatura diferente). |

### Por que separamos a Release oficial do Debug de distribuição?

1. **Performance da CI de release:** antes do corte, `assembleDebug` e `assembleRelease` rodavam juntos no mesmo comando Gradle. Separados, o Debug não disputa CPU/RAM com `kspReleaseKotlin`, `compileReleaseKotlin` e R8, deixando a publicação de produção mais previsível.
2. **Menor privilégio de segurança:** o workflow de produção acessa **apenas** os 4 secrets `KEYSTORE_*`; o workflow manual de Debug acessa **apenas** os 4 secrets `DEBUG_KEYSTORE_*` e usa `permissions: contents: read` (sem permissão para criar tags ou Releases).
3. **Uso real e zero poluição no repositório:** o APK Debug raramente é usado no dia a dia — serve principalmente para validar fases grandes no dispositivo. Como o disparo é manual (`workflow_dispatch`) e a saída vai para **Artifact** (em vez de GitHub Release), não há tags `debug-*` nem risco de confundir a aba *Releases*.
4. **Ciclos de vida independentes:** às vezes a validação é feita direto na versão oficial; quando precisar da versão Debug, basta disparar o workflow no commit/branch desejado sem cortar uma release de produção.

> **Regra de segurança:** **nunca** use a keystore de produção para assinar um APK `debuggable`. Em `verify-and-package-debug.sh`, o fingerprint do APK é validado contra a keystore exclusiva de Debug e pode opcionalmente rejeitar um fingerprint proibido via `FORBID_CERT_SHA256` (uso local opcional; não é configurado como secret no workflow de Debug).

---

## 2. Gerar as Keystores (configuração única)

> **Importante:** guarde ambos os arquivos `.jks` e suas senhas em cofre seguro / backup offline. Perder a chave de produção ou a chave debug impede upgrades in-place da respectiva variante sem desinstalar. **Nunca faça commit de keystores no Git.**

### 2.1 Keystore de Produção (Release)

```bash
mkdir -p ~/keystores
keytool -genkeypair -v \
  -keystore ~/keystores/peregrinus-release.jks \
  -alias peregrinus \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

Para conferir o fingerprint SHA-256 do certificado de produção:

```bash
keytool -list -v -keystore ~/keystores/peregrinus-release.jks -alias peregrinus | grep SHA256
```

### 2.2 Keystore Exclusiva de Distribuição Debug

Crie uma segunda keystore **independente** exclusiva para os APKs Debug gerados por `android-debug-dist.yml`:

```bash
keytool -genkeypair -v \
  -keystore ~/keystores/peregrinus-debug.jks \
  -alias peregrinus-debug \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

---

## 3. Configurar os GitHub Secrets (isolados por workflow)

Os 8 secrets ficam isolados por workflow:

| Secret | Workflow | Conteúdo |
| :--- | :--- | :--- |
| `KEYSTORE_BASE64` | `android-release.yml` | `peregrinus-release.jks` em Base64 |
| `KEYSTORE_PASSWORD` | `android-release.yml` | Senha da keystore de produção |
| `KEY_ALIAS` | `android-release.yml` | Alias da chave de produção (ex.: `peregrinus`) |
| `KEY_PASSWORD` | `android-release.yml` | Senha da chave de produção |
| `DEBUG_KEYSTORE_BASE64` | `android-debug-dist.yml` | `peregrinus-debug.jks` em Base64 |
| `DEBUG_KEYSTORE_PASSWORD` | `android-debug-dist.yml` | Senha da keystore debug de distribuição |
| `DEBUG_KEY_ALIAS` | `android-debug-dist.yml` | Alias da chave debug (ex.: `peregrinus-debug`) |
| `DEBUG_KEY_PASSWORD` | `android-debug-dist.yml` | Senha da chave debug |

O CI de PR (`android-ci.yml`) e o `./gradlew assembleDebug` local continuam funcionando sem nenhum secret configurado (APK debug **unsigned**).

Cadastro via GitHub CLI (`gh`):

```bash
# Release (produção)
base64 -w 0 ~/keystores/peregrinus-release.jks | gh secret set KEYSTORE_BASE64
gh secret set KEYSTORE_PASSWORD
gh secret set KEY_ALIAS --body "peregrinus"
gh secret set KEY_PASSWORD

# Debug de distribuição (verificação manual)
base64 -w 0 ~/keystores/peregrinus-debug.jks | gh secret set DEBUG_KEYSTORE_BASE64
gh secret set DEBUG_KEYSTORE_PASSWORD
gh secret set DEBUG_KEY_ALIAS --body "peregrinus-debug"
gh secret set DEBUG_KEY_PASSWORD

gh secret list
```

### Uso local opcional (assinatura Debug de distribuição)

No Gradle (`app/build.gradle.kts`), os 4 parâmetros podem ser passados por variáveis de ambiente (`DEBUG_KEYSTORE_PATH`, `DEBUG_KEYSTORE_PASSWORD`, `DEBUG_KEY_ALIAS`, `DEBUG_KEY_PASSWORD`) ou propriedades Gradle equivalentes (`-PdebugKeystorePath=...`, `-PdebugKeystorePassword=...`, `-PdebugKeyAlias=...`, `-PdebugKeyPassword=...`). O mesmo vale para release (`RELEASE_KEYSTORE_PATH`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` ou `-PreleaseKeystorePath=...`, etc.).

Configuração parcial (1 a 3 parâmetros) é rejeitada com `GradleException` sem imprimir valores sensíveis. Sem os 4 parâmetros `DEBUG_*`, o build type `debug` mantém `signingConfig = null` e continua gerando `app-debug-unsigned.apk`.

### Opcional: branch protection exigindo o agregador da CI

Em **Settings → Branches → Branch protection rules** para `main`, marque a exigência de status check e selecione **`build-and-test`** (agregador de `.github/workflows/android-ci.yml`). Assim PRs só integram com `tests-and-coverage`, `lint-and-debug-apk` e `release-r8-check` verdes.

---

## 4. Publicar uma Nova Versão de Produção (Git Tag)

O CD de produção é disparado automaticamente ao enviar uma tag SemVer:

- **Versão estável**: `vMAJOR.MINOR.PATCH` (ex.: `v0.1.0`)
- **Pre-release**: `vMAJOR.MINOR.PATCH-alpha.N`, `-beta.N` ou `-rc.N` (ex.: `v0.1.0-rc.1`) — marcada automaticamente como *Pre-release* no GitHub.

```bash
git switch main
git pull --ff-only
git tag -a v0.1.0 -m "Release v0.1.0"
git push origin v0.1.0
```

O workflow [android-release.yml](../.github/workflows/android-release.yml) executa:

1. Resolução única de `VERSION_NAME`, `VERSION_CODE` e `IS_PRERELEASE` via [scripts/resolve-release-version.sh](../scripts/resolve-release-version.sh).
2. Validação dos 4 secrets de produção e verificação de que a tag não possui release publicada nem draft existente.
3. Decodificação da keystore em `${RUNNER_TEMP}/release.jks` (`umask 077`, `chmod 600`).
4. `python3 -B -m unittest discover -s tools/tests`, `testDebugUnitTest`, `koverVerifyDebug` e `lintDebug`.
5. Compilação assinada de `assembleRelease` (R8 + shrink) com `-PversionName`/`-PversionCode`.
6. Verificação via [scripts/verify-and-package-release.sh](../scripts/verify-and-package-release.sh):
   - `apksigner verify --verbose --print-certs` + comparação do SHA-256 contra a keystore de produção;
   - `aapt2 dump badging` validando `applicationId = org.peregrinus.app`, nome `Peregrinus`, `versionName`/`versionCode` e ausência da flag `application-debuggable`;
   - geração e validação (`sha256sum -c`) dos 2 assets:
     - `peregrinus-<tag>.apk` e `peregrinus-<tag>.apk.sha256`
7. Criação como **draft**, validação de presença dos 2 assets na GitHub Release e somente então publicação (`--draft=false`).
8. Remoção garantida da keystore temporária em step `if: always()`.

### Fórmula de `versionCode` de Produção (Monotônica)

Calculada por `scripts/resolve-release-version.sh`:

`MAJOR * 1_000_000 + MINOR * 10_000 + PATCH * 100 + OFFSET`

- Estável (sem sufixo): `OFFSET = 99` (`v0.1.0` → `10099`)
- `-rc.N`: `OFFSET = 70 + N` (`v0.1.0-rc.1` → `10071`)
- `-beta.N`: `OFFSET = 40 + N` (`v0.1.0-beta.1` → `10041`)
- `-alpha.N`: `OFFSET = 10 + N` (`v0.1.0-alpha.1` → `10011`)

Limites validados: `major <= 2099`, `minor <= 99`, `patch <= 99` e número do sufixo pré-release `<= 28`; sufixos fora de `alpha`/`beta`/`rc` são rejeitados.

---

## 5. Gerar, Baixar e Instalar o Debug de Distribuição (Manual / Agentes)

### 5.1 Disparar o build (sem criar Git Tag)

Pelo navegador em **Actions → Android Debug Distribution → Run workflow**, ou via `gh`:

```bash
# Disparar na main (ou passe --ref <branch> para testar uma fase em branch)
gh workflow run android-debug-dist.yml --ref main -f reason="Verificação pós-onda"

# Descobrir e acompanhar a execução mais recente
gh run list --workflow=android-debug-dist.yml --limit 1
gh run watch <run-id>
```

O workflow [android-debug-dist.yml](../.github/workflows/android-debug-dist.yml) executa:

1. Validação dos 4 secrets `DEBUG_KEYSTORE_*` (sem tocar nos secrets de produção).
2. Resolução independente de `VERSION_NAME` e `VERSION_CODE` via [scripts/resolve-debug-version.sh](../scripts/resolve-debug-version.sh).
3. Decodificação da keystore em `${RUNNER_TEMP}/debug-dist.jks` (`umask 077`, `chmod 600`).
4. Compilação assinada de `assembleDebug` com `-PversionName` e `-PversionCode`.
5. Verificação via [scripts/verify-and-package-debug.sh](../scripts/verify-and-package-debug.sh):
   - `apksigner verify --verbose --print-certs` + comparação do SHA-256 contra a keystore exclusiva de Debug;
   - `aapt2 dump badging` validando `applicationId = org.peregrinus.app.debug`, nome `Peregrinus (Debug)`, `versionName`/`versionCode` e presença da flag `application-debuggable`;
   - geração e validação (`sha256sum -c`) dos 2 assets:
     - `peregrinus-debug-YYYYMMDD-<short_sha>.apk` e `.sha256`
6. Upload do artifact `peregrinus-debug-dist-apk` com retenção de **30 dias** e resumo no *Job Summary* com os comandos prontos de download/instalação.
7. Remoção garantida da keystore temporária em step `if: always()`.

### 5.2 Baixar, verificar integridade e instalar

```bash
gh run download <run-id> -n peregrinus-debug-dist-apk -D ./debug-apk
cd ./debug-apk
sha256sum -c peregrinus-debug-*.apk.sha256
adb install -r peregrinus-debug-*.apk
```

### 5.3 Fórmula de `versionCode` de Debug (Independente)

Calculada por `scripts/resolve-debug-version.sh`:

- `VERSION_CODE = epoch_seconds / 60` (minutos desde Unix epoch, ex.: `29970530` em 2026-12-25)
- `VERSION_NAME = debug-YYYYMMDD-<short_sha>` (ex.: `debug-20261225-abcdef1`)

**Decisões e restrições verificadas:**
- **Sem colisão com o versionCode de produção:** o script rejeita qualquer valor `<= 1` e `>= 2147483647` (`Int.MAX_VALUE`), garantindo `versionCode` positivo e sem overflow em `Int` de 32 bits.
- **Estabilidade:** `epoch_seconds / 60` independe de `github.run_number` (sobrevive a rename/recriação do workflow) e permite `adb install -r` em builds sucessivos; overrides `DEBUG_EPOCH_SECONDS` e `DEBUG_COMMIT_SHA` existem para testes determinísticos.

---

## 6. Instalar / Atualizar Produção e Migrar Debug Anterior

### Produção (Release)

```bash
sha256sum -c peregrinus-v0.1.0.apk.sha256
adb install -r peregrinus-v0.1.0.apk
```

### Migração de instalação Debug anterior

Antes da separação de `applicationId`, builds de debug usavam `org.peregrinus.app` (sem sufixo `.debug`). Para migrar para o Debug de Distribuição:

1. Exporte seus dados de teste pelo backup local JSON em **Plano → Backup local (JSON)**.
2. Se não houver a produção instalada, desinstale o app de debug antigo (`org.peregrinus.app`) — **nunca desinstale a produção (`org.peregrinus.app`) para migrar o Debug**.
3. Instale o APK baixado de `peregrinus-debug-dist-apk` (`org.peregrinus.app.debug`) e importe o backup se necessário.

A partir daí, todos os builds futuros de `android-debug-dist.yml` atualizarão a variante Debug in-place preservando os dados de teste.

---

## 7. Validar os Scripts Localmente

Para testar os dois fluxos de resolução de versão, rejeição de configuração parcial e `versionCode` inválido no Gradle, assinatura com keystores descartáveis isoladas, verificação `apksigner`/`aapt2` e casos negativos (keystore errada, `FORBID_CERT_SHA256` coincidindo, metadados divergentes e arquivos ausentes):

```bash
bash scripts/test-release-packaging.sh
```

Para exercitar o verificador de fingerprint proibido em um APK Debug de distribuição já gerado (uso local opcional):

```bash
DEBUG_KEYSTORE_PASSWORD="$DEBUG_KEYSTORE_PASSWORD" \
FORBID_CERT_SHA256="$(keytool -list -v -keystore ~/keystores/peregrinus-release.jks -alias peregrinus | sed -n 's/^[[:space:]]*SHA256:[[:space:]]*//p' | head -n 1)" \
./scripts/verify-and-package-debug.sh \
  "debug-20261225-abcdef1" "29970530" \
  "app/build/outputs/apk/debug/app-debug.apk" \
  ~/keystores/peregrinus-debug.jks "peregrinus-debug" \
  ./debug-assets
```

Consulte também [build.md](build.md) (build local unsigned, Kover e R8) e [testing.md](testing.md) (gates da CI).
