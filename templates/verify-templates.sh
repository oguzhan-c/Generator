#!/usr/bin/env bash
# Şablonları doğrular: canfxgen ve şablonu yeni bir yerel sürümle paketleyip kurar, farklı seçeneklerle üç çözüm üretir,
# kurulu canfxgen ile CRUD üretip her birini derler. Çıktı: <repo>/templates.log
#
# CanFx paketleri nuget.org'dan gelir (Directory.Build.props → CanFxVersion). Yayınlanmamış Core paketleriyle denemek
# için: Core'da build/pack-local.sh, sonra
#   CANFX_VERSION=$(cat ../Core/artifacts/local-version.txt) CANFX_FEED=$PWD/../Core/artifacts/packages templates/verify-templates.sh
# Yayınlanmamış raporlama paketleri (Reporting reposu, build/pack-local.sh):
#   CANFX_REPORTING_VERSION=$(cat ../Reporting/artifacts/local-version.txt) CANFX_REPORTING_FEED=$PWD/../Reporting/artifacts/packages templates/verify-templates.sh
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/artifacts/template-test"
LOG="$ROOT/templates.log"

: > "$LOG"
step() { echo "=== $*" | tee -a "$LOG"; }

# canfxgen ve şablon aynı yeni yerel sürümle paketlenir ve kurulur (build/pack-local.sh).
step "Paketleme ve kurulum (build/pack-local.sh --install)"
"$ROOT/build/pack-local.sh" --install >>"$LOG" 2>&1 || { step "HATA: paketleme/kurulum"; exit 1; }
VERSION="$(cat "$ROOT/artifacts/local-version.txt")"
step "Sürüm: $VERSION"

# Yerel CanFx paketleri verildiyse şablon onları kullanır (nuget.config'e kaynak olarak eklenir).
if [[ -n "${CANFX_FEED:-}" ]]; then
  step "CanFx: ${CANFX_VERSION:-?} ($CANFX_FEED)"
else
  step "CanFx: $(sed -n 's:.*<CanFxVersion>\(.*\)</CanFxVersion>.*:\1:p' "$ROOT/Directory.Build.props" | head -n 1) (nuget.org)"
fi
if [[ -n "${CANFX_REPORTING_FEED:-}" ]]; then
  step "CanFx.Reporting: ${CANFX_REPORTING_VERSION:-?} ($CANFX_REPORTING_FEED)"
else
  step "CanFx.Reporting: $(sed -n 's:.*<CanFxReportingVersion>\(.*\)</CanFxReportingVersion>.*:\1:p' "$ROOT/Directory.Build.props" | head -n 1) (nuget.org)"
fi

rm -rf "$OUT" && mkdir -p "$OUT"
failed=0

# Şablonda git'in yok saydığı kaynak dosya: yerelde paketlenir ama CI'daki (depodan) pakette olmaz.
ignored="$(cd "$ROOT" && GIT_OPTIONAL_LOCKS=0 git ls-files --others --ignored --exclude-standard templates/CanFx.Templates/content \
  | grep -vE '/(bin|obj)/|\.DS_Store$' || true)"
if [[ -n "$ignored" ]]; then
  step "HATA: şablonda git'in yok saydığı dosyalar var (.gitignore desenini düzelt):"
  printf '  %s\n' $ignored | tee -a "$LOG"
  failed=1
else
  step "TAMAM: şablonun tüm dosyaları git'te"
fi

# Yayınlanmamış paketler (nuget.config'e kaynak + eşleme eklenir): CanFx.* → CANFX_FEED, CanFx.Reporting* →
# CANFX_REPORTING_FEED. Yalnızca biri verildiyse diğeri nuget.org'dan gelir (daha özel desen kazanır).
add_local_feed() {
  python3 - "$1" "${CANFX_FEED:-}" "${CANFX_REPORTING_FEED:-}" <<'PY'
import sys
path, core, reporting = sys.argv[1], sys.argv[2], sys.argv[3]
text = open(path, encoding="utf-8").read()
sources, mappings = [], []
if core:
    sources.append(f'    <add key="canfx-local" value="{core}" />')
    mappings.append('    <packageSource key="canfx-local">\n      <package pattern="CanFx.*" />\n    </packageSource>')
if reporting:
    sources.append(f'    <add key="canfx-reporting-local" value="{reporting}" />')
    mappings.append('    <packageSource key="canfx-reporting-local">\n      <package pattern="CanFx.Reporting*" />\n    </packageSource>')
elif core:
    # nuget.org eşlemesi dosyada zaten var: aynı anahtar iki kez yazılamaz, desen var olan eşlemeye eklenir.
    text = text.replace('      <package pattern="*" />', '      <package pattern="*" />\n      <package pattern="CanFx.Reporting*" />', 1)
text = text.replace("  </packageSources>", "\n".join(sources) + "\n  </packageSources>", 1)
text = text.replace("  </packageSourceMapping>", "\n".join(mappings) + "\n  </packageSourceMapping>", 1)
open(path, "w", encoding="utf-8").write(text)
PY
}

# Şablonun kod adı kuralı (AppCodeName): harf, rakam, nokta ve alt çizgi dışı → "_" (My-Shop → My_Shop); rakamla başlayan
# bölüme alt çizgi eklenir (Shop.2 → Shop._2), C# ad alanı rakamla başlayamaz.
code_name() { printf '%s' "${1//[^A-Za-z0-9_.]/_}" | sed -E 's/(^|\.)([0-9])/\1_\2/g'; }

# variant <ad> <veritabanı: postgres | sqlserver | sqlite | none> <şablon seçenekleri...>
# Şablon veritabanı seçmez (sağlayıcılar yorum satırı olarak hazır, paket yok); kullanıcının seçimi taklit edilir:
# postgres / sqlserver paket + canfxgen database, sqlite docker'sız açılış testi içindir, none hiç dokunmaz.
variant() {
  local name="$1" database="$2"; shift 2
  step "Çözüm: $name (veritabanı: $database; $*)"
  if ! dotnet new canfx-monolith -n "$name" -o "$OUT/$name" "$@" >>"$LOG" 2>&1; then
    step "HATA: $name üretilemedi"; failed=1; return
  fi
  [[ -n "${CANFX_FEED:-}${CANFX_REPORTING_FEED:-}" ]] && add_local_feed "$OUT/$name/nuget.config"
  # Kullanıcının yapacağı gibi: paketi dotnet add package (canfxgen'in verdiği komut: Microsoft paketleri EF Core sürümüyle
  # aynı, .config/dotnet-tools.json → dotnet-ef), gerisi kurulu canfxgen'in "database" komutu (Rider: CanFx → Database);
  # sqlite yalnızca açılış testi için (choose-database.py).
  if [[ "$database" != "none" ]]; then
    local ef
    ef=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["tools"]["dotnet-ef"]["version"])' "$OUT/$name/.config/dotnet-tools.json")
    local version=(--version "$ef")
    local package chooser=("$HOME/.dotnet/tools/canfxgen" database "$database")
    case "$database" in
      postgres) package=Npgsql.EntityFrameworkCore.PostgreSQL; version=(--version "${ef%%.*}.0.0") ;;   # ana sürüm EF Core'unkiyle aynı (11 yalnızca .NET 11)
      sqlserver) package=Microsoft.EntityFrameworkCore.SqlServer ;;   # + Pkcs (aşağıda; README'deki adım)
      sqlite) package=Microsoft.EntityFrameworkCore.Sqlite; chooser=(python3 "$ROOT/templates/choose-database.py" "$OUT/$name" sqlite) ;;
    esac
    local project="src/$(code_name "$name").Persistence"
    if ! (cd "$OUT/$name" && dotnet add "$project" package "$package" ${version[@]+"${version[@]}"} \
          && { [[ "$database" != "sqlserver" ]] || dotnet add "$project" package System.Security.Cryptography.Pkcs --version "$ef"; } \
          && "${chooser[@]}") >>"$LOG" 2>&1; then
      step "HATA: $name veritabanı seçilemedi ($database)"; failed=1; return
    fi
  fi
  if dotnet build "$OUT/$name/$(code_name "$name").slnx" -c Debug >>"$LOG" 2>&1; then
    step "TAMAM: $name derlendi"
    if (cd "$OUT/$name" && dotnet test --no-build) >>"$LOG" 2>&1; then
      step "TAMAM: $name testleri geçti"
    else
      step "HATA: $name testleri geçmedi"; failed=1
    fi
  else
    step "HATA: $name derlenemedi"; failed=1
  fi
  # Kalan TODO sayısı (bilgi)
  echo "    TODO(canfxgen): $(grep -r --include=*.cs --include=*.json --include=*.config 'TODO(canfxgen)' "$OUT/$name" | wc -l | tr -d ' ')" | tee -a "$LOG"
}

variant Minimal sqlite --IdKeyType int --Otp false --EmailTwoFactor false --Passkey false --AuditTrail false --Postman false
variant Full postgres --MultiTenancy true --ExternalLogin true --Redis true --EventBus true --Hangfire true \
  --FileStorage true --Search true --Realtime true --Sms true --Settings true --Reporting true --OpenTelemetry true
variant Tenant sqlserver --IdKeyType long --ExternalLogin true --MultiTenancy true --Settings true --Hangfire true \
  --EventBus true --Resilience true --Captcha true
# Tire ve nokta içeren ad: proje referansları, namespace'ler ve docker/bucket adları tutarlı olmalı
variant My-Shop.Api none --IdKeyType int --Redis true --FileStorage true --Otp false --Passkey false   # 2FA yalnızca e-posta
# Kimlik özelliklerinin kalan bileşimi: yalnızca OTP + dış hesapla giriş (kapalı özelliklerin kodu üretilmez); adın son
# bölümü rakamla başlar (Otp.Only.2 → Otp.Only._2): ad alanı geçerli olmalı
variant Otp.Only.2 none --EmailTwoFactor false --Passkey false --ExternalLogin true --EventBus true

# ---------------------------------------------------------------- açılış
# Derlenen uygulama gerçekten açılıyor mu (DI kayıtları, ayarların okunması, veritabanı hazırlığı)? SQLite'lı Minimal
# docker gerektirmez: açılıp /health/live 200 dönmeli.
smoke() {
  local name="$1" port="$2"
  local project="$OUT/$name/src/$(code_name "$name").WebAPI"
  [[ -d "$project" ]] || return
  step "Açılış: $name"
  local log="$OUT/$name/run.log"
  ( cd "$project" && ASPNETCORE_ENVIRONMENT=Development ASPNETCORE_URLS="http://127.0.0.1:$port" DevServices__Enabled=false \
      Security__Jwt__SigningKey='verify-signing-key-0123456789abcdef01' Security__VerificationCodeKey='verify-code-key-0123456789abcdef0123' \
      dotnet run --no-build --no-launch-profile >"$log" 2>&1 ) &
  local pid=$! code="000"
  for _ in $(seq 1 60); do
    sleep 1
    code="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$port/health/live" || true)"
    [[ "$code" == "200" ]] && break
    kill -0 "$pid" 2>/dev/null || break
  done
  pkill -f "$(code_name "$name").WebAPI" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
  if [[ "$code" == "200" ]]; then
    step "TAMAM: $name açıldı (/health/live 200)"
  else
    step "HATA: $name açılmadı (ayrıntı: $log)"
    grep -m 5 -E "Exception|error|hata" "$log" | tee -a "$LOG"
    failed=1
  fi
}

smoke Minimal 5391

# ---------------------------------------------------------------- canfxgen
# Üretilen çözümlere iki entity eklenir (biri fabrika/Update metotlu, biri metotsuz: TODO yolları) ve CRUD üretilip
# yeniden derlenir.
step "canfxgen testleri"
if dotnet run --project "$ROOT/tests/CanFx.Generator.Tests" >>"$LOG" 2>&1; then step "TAMAM: canfxgen testleri"; else step "HATA: canfxgen testleri"; failed=1; fi

# Kurulu (paketlenmiş) canfxgen kullanılır: paketin kendisi de denenmiş olur.
CANGEN=("$HOME/.dotnet/tools/canfxgen")
step "canfxgen sürümü: $("${CANGEN[@]}" version 2>&1)"

generate() {
  local name="$1"
  local code; code="$(code_name "$name")"
  local domain="$OUT/$name/src/$code.Domain"
  [[ -d "$domain" ]] || return
  step "canfxgen: $name (Brand, Tag)"
  mkdir -p "$domain/Catalog" "$domain/Tags"
  cat > "$domain/Catalog/Brand.cs" <<CS
using CanFx.Domain.Auditing;
using CanFx.Domain.Results;

namespace $code.Domain.Catalog;

public enum BrandTier { Standard, Premium }

[Audited]
public sealed class Brand : FullAuditedAggregateRoot<Guid>
{
    public const int NameMaxLength = 60;
    public const int DescriptionMaxLength = 500;

    private Brand() => Name = string.Empty;

    private Brand(Guid id) : base(id) => Name = string.Empty;

    public string Name { get; private set; }

    public string? Description { get; private set; }

    public bool IsActive { get; private set; } = true;

    public BrandTier Tier { get; private set; }

    public static Result<Brand> Create(string name, string? description, BrandTier tier) =>
        new Brand(Guid.CreateVersion7()) { Name = name.Trim(), Description = description, Tier = tier };

    public Result<Success> Update(string name, string? description, bool isActive)
    {
        Name = name.Trim();
        Description = description;
        IsActive = isActive;
        return Result.Success;
    }
}
CS
  cat > "$domain/Tags/Tag.cs" <<CS
using CanFx.Domain.Entities;

namespace $code.Domain.Tags;

public sealed class Tag : Entity<int>
{
    public string Name { get; set; } = string.Empty;

    public int UsageCount { get; set; }
}
CS
  run_cangen() { (cd "$OUT/$name" && "${CANGEN[@]}" "$@") >>"$LOG" 2>&1 || { step "HATA: canfxgen $* ($name)"; failed=1; }; }
  run_cangen generate entity Color                            # yeni entity (taban sınıf seçenekleri yorumda)
  run_cangen generate crud Color
  run_cangen generate crud Brand                              # tüm mekanizmalar
  run_cangen generate crud Tag -s                             # yalnızca yetki: transaction yok, önbellek yok, dinamik sorgu yok
  run_cangen generate dynamic-query Tag                       # dinamik sorgu sonradan
  run_cangen generate fake-data Brand --count 5               # sahte veri: HasData literal'leri (CanFx.FakeData)
  run_cangen generate fake-data Color --count 3 --seed 7
  run_cangen disable caching dynamic-query Brand              # mekanizmaları sonradan kapat / aç
  run_cangen enable caching logging Tag
  run_cangen disable secured GetByIdTagQuery
  run_cangen rate-limit reports GetListBrandQuery --permit 20 --partition-by Tenant   # politikayı uca bağla
  run_cangen rate-limit sensitive TagsController.Delete
  if [[ "$name" == "Minimal" ]]; then
    run_cangen add feature redis                              # şablon farkı projeye yama olarak
    run_cangen add feature search
    run_cangen add feature audit-trail                        # modüller (tablo ekler)
    run_cangen add feature settings
    run_cangen add feature reporting
    run_cangen add feature otp                                # kimlik özellikleri sonradan (tabloları zaten var)
    run_cangen add feature passkey
    run_cangen add feature external-login
    run_cangen add feature multi-tenancy                      # sütun ekler; veri taşıma kullanıcıda
    run_cangen add feature resilience
    run_cangen remove feature kvkk                            # varsayılan açık gelir: çıkar ve geri ekle
    run_cangen add feature kvkk
    run_cangen add feature captcha                            # giriş / kayıt uçlarına [RequireCaptcha]; kapalı gelir
    run_cangen add feature event-bus                          # outbox tabloları; broker yok (TODO)
    run_cangen generate report-source Brand --report Markalar # rapor kaynağı (işaret, yamayla gelen şablondan) + rapor dosyası
    run_cangen generate report-source Tag --name etiketler --fields "Name" --captions "Name=Etiket"   # int anahtar, denetimsiz
    run_cangen report validate src/Minimal.Persistence/Reports/Markalar.cfxreport
  fi
  if [[ "$name" == "Full" ]]; then
    run_cangen remove feature realtime
    run_cangen remove feature reporting
    run_cangen remove feature email-two-factor
    run_cangen remove feature external-login
    run_cangen remove feature event-bus                       # outbox tabloları kalkar
  fi
  if [[ "$name" == "My-Shop.Api" ]]; then
    run_cangen add feature otp                                # yalnızca e-posta 2FA → ikisi birden
    run_cangen remove feature email-two-factor                # → yalnızca OTP
    run_cangen add feature event-bus                          # broker'sız (süreç içi, TODO ile)
  fi
  run_cangen generate command SyncBrand Brands -e Put
  run_cangen generate query GetBrandByName Brands
  if dotnet build "$OUT/$name/$(code_name "$name").slnx" -c Debug >>"$LOG" 2>&1; then
    step "TAMAM: $name + canfxgen derlendi"
  else
    step "HATA: $name + canfxgen derlenemedi"; failed=1
  fi
}

generate Minimal
generate Full
generate My-Shop.Api

# ---------------------------------------------------------------- standart
# Şablonla gelen (Auth, Account, Roles ...) ve canfxgen'in ürettiği (Brands ...) özellikler aynı kurala uyar:
#   Features/{Özellik}/Constants/ + Rules/  (mesajlar, yetkiler, iş kuralları)
#   Commands|Queries/{İstek}/  {İstek}.cs, {İstek}Handler.cs, {İstek}Validator.cs, {...}Response.cs / {...}Dto.cs
#   dosya başına tek tip ve dosya adı = tip adı (Domain hariç: entity dosyaları kullanıcının).
#   metinler kodda değil Features/{Özellik}/Localization/*.{dil}.json'da; her kodun her dilde metni var.
#   hatalar exception (Rules) ile; istekler Result<T> dönmez.
standards() {
  local name="$1"
  local features="$OUT/$name/src/$(code_name "$name").Application/Features"
  [[ -d "$features" ]] || return
  local problems=""
  local f d

  f="$(grep -rlE 'IRequest<Result<|Task<Result<|IRequestHandler<[^>]*Result<' --include=*.cs "$features" || true)"
  [[ -n "$f" ]] && problems+=$'\n  Result dönen istek (exception + Rules kullanılmalı):\n'"$f"

  for f in $(grep -rlE 'AbstractValidator<' --include=*.cs "$features"); do
    grep -qE 'IRequest(<|,|[[:space:]]|$)' "$f" && problems+=$'\n  Validator istek dosyasında (ayrı {İstek}Validator.cs olmalı): '"$f"
  done

  for f in $(grep -rlE 'IRequest(<|,|[[:space:]]|$)' --include=*.cs "$features"); do
    grep -qE '(record|class) [A-Za-z0-9_]+(Response|Dto)\b' "$f" && problems+=$'\n  Yanıt/DTO istek dosyasında (ayrı dosya olmalı): '"$f"
  done

  # Dosya başına tek tip, dosya adı = tip adı (şablon ve canfxgen kodu; Domain'deki entity'ler kullanıcının)
  local src="$OUT/$name/src" n t
  while IFS= read -r f; do
    n="$(grep -cE '^(public|internal) ([a-z]+ )*(class|record|interface|enum|struct) ' "$f" || true)"
    t="$(grep -oE '^(public|internal) ([a-z]+ )*(class|record|interface|enum|struct) [A-Za-z0-9_]+' "$f" | head -1 | awk '{print $NF}')"
    if [[ "$n" -gt 1 ]]; then
      problems+=$'\n  Dosyada birden çok tip (her tip kendi dosyasında olmalı): '"$f"
    elif [[ "$n" -eq 1 && "$t" != "$(basename "$f" .cs)" ]]; then
      problems+=$'\n  Dosya adı tip adıyla aynı değil ('"$t"'): '"$f"
    fi
  done < <(find "$src" -name '*.cs' -not -path '*/obj/*' -not -path '*/bin/*' -not -path '*.Domain/*')

  # Her hata kodunun her dilde metni olmalı (metinler Features/*/Localization/*.{dil}.json'da)
  local missing
  if ! missing="$(python3 "$ROOT/templates/check-translations.py" "$OUT/$name/src/$(code_name "$name").Application")"; then
    problems+=$'\n  Eksik çeviri:\n'"$missing"
  fi

  for d in "$features"/*/; do
    [[ -d "$d/Constants" && -d "$d/Rules" ]] || problems+=$'\n  Constants/ ya da Rules/ eksik: '"$d"
  done

  if [[ -n "$problems" ]]; then
    step "HATA: $name standarda uymuyor:"
    echo "$problems" | tee -a "$LOG"
    failed=1
  else
    step "TAMAM: $name standarda uygun (Constants/Rules, dosya başına tek tip, ayrı handler/validator/yanıt, çeviriler tam, Result yok)"
  fi
}
standards Minimal
standards Full
standards Tenant
standards Otp.Only.2
standards My-Shop.Api

[[ $failed == 0 ]] && step "HEPSİ TAMAM" || step "HATALAR VAR (ayrıntı yukarıda)"
