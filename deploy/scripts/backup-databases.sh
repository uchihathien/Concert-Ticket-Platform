#!/usr/bin/env bash
# Sao lưu cả mười hai database trong cụm Postgres của NexaTicket.
#
#   ./backup-databases.sh                      # vào deploy/compose/backups
#   BACKUP_DIR=/mnt/nas/nexaticket ./backup-databases.sh
#   BACKUP_S3_URI=s3://<bucket>/nexaticket ./backup-databases.sh   # chép thêm ra ngoài máy chủ
#
# Chạy TỪ MÁY CHỦ, gọi vào container qua `docker compose exec`. Không chạy trong container: đích
# đến của bản sao lưu phải nằm ngoài vòng đời của container, và lý tưởng là ngoài cả máy chủ.
#
# LỊCH CHẠY: deploy/systemd/nexaticket-backup.timer, cài bằng deploy/scripts/install-backup-timer.sh.
# Script này không tự chạy — trước khi có timer đó, nó chỉ là một file nằm trong repo, và "đã có
# script sao lưu" bị hiểu nhầm thành "đã có sao lưu". Nếu dùng cron thay cho systemd:
#   17 20 * * *  /srv/nexaticket/deploy/scripts/backup-databases.sh >> /var/log/nexaticket-backup.log 2>&1
#
# RA NGOÀI MÁY CHỦ: thư mục mặc định nằm CÙNG Ổ ĐĨA với database — mất ổ là mất cả hai. Đặt
# `BACKUP_S3_URI` (biến môi trường, hoặc một dòng trong deploy/compose/.env) để mỗi lần chạy chép
# thêm các file vừa tạo lên S3. Role của máy chủ cần quyền `s3:PutObject` vào đúng tiền tố đó; nên
# bật versioning hoặc Object Lock trên bucket, để một máy chủ bị chiếm không xoá được bản sao lưu
# của chính nó. Chưa đặt thì script vẫn chạy, và NHẮC ở mỗi lần chạy.
#
# ------------------------------------------------------------------------------------------------
# MỘT BẢN SAO LƯU CHƯA TỪNG ĐƯỢC PHỤC HỒI KHÔNG PHẢI LÀ BẢN SAO LƯU — NÓ LÀ MỘT FILE.
# Xem `restore-database.sh` và mục §7 của plan/production-checklist.md.
# ------------------------------------------------------------------------------------------------
set -euo pipefail

COMPOSE_FILE="${COMPOSE_FILE:-$(dirname "$0")/../compose/prod.yml}"
ENV_FILE="${ENV_FILE:-$(dirname "$0")/../compose/.env}"
BACKUP_DIR="${BACKUP_DIR:-$(dirname "$0")/../compose/backups}"

# Số ngày giữ lại. Sổ cái giữ LÂU HƠN phần còn lại: đó là sổ tiền, và nghĩa vụ đối soát kéo dài hơn
# nhiều so với nhu cầu vận hành (custodial-funds.md).
KEEP_DAYS="${KEEP_DAYS:-14}"
KEEP_DAYS_LEDGER="${KEEP_DAYS_LEDGER:-370}"

# Thêm service có database mới thì thêm vào ĐÂY — đối chiếu với deploy/compose/initdb/01-databases.sql.
# `ai_chatbox` từng bị sót: hội thoại hỗ trợ và hồ sơ chuyển cho nhân viên nằm ở đó.
DATABASES=(identity catalog inventory ordering payment ledger payout ticketing notification analytics ai_chatbox keycloak)

# Đích ngoài máy chủ: biến môi trường thắng, không có thì đọc từ .env của compose.
if [ -z "${BACKUP_S3_URI:-}" ] && [ -r "$ENV_FILE" ]; then
  BACKUP_S3_URI="$(grep -E '^BACKUP_S3_URI=' "$ENV_FILE" | head -1 | cut -d= -f2- || true)"
fi
BACKUP_S3_URI="${BACKUP_S3_URI:-}"

stamp=$(date +%Y%m%d-%H%M%S)
mkdir -p "$BACKUP_DIR"

compose() {
  docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" "$@"
}

echo "[$(date -Iseconds)] Bat dau sao luu -> $BACKUP_DIR"
failed=0
created=()

for db in "${DATABASES[@]}"; do
  out="$BACKUP_DIR/${db}_db-$stamp.dump"

  # `--format=custom`: nén sẵn, và cho phép phục hồi CHỌN LỌC từng bảng bằng pg_restore. Bản
  # `.sql` thuần chỉ phục hồi được tất-cả-hoặc-không-gì, và lúc cần dùng tới bản sao lưu thì gần
  # như luôn là lúc chỉ muốn lấy lại một bảng.
  #
  # Ghi ra stdout rồi chuyển hướng ở phía máy chủ: `-f` bên trong container sẽ ghi vào filesystem
  # của container, tức là vào đúng thứ mà bản sao lưu sinh ra để sống sót qua.
  #
  # stderr của pg_dump KHÔNG bị nuốt: nó đi thẳng ra log của lần chạy. Bản trước gắn `2>/dev/null`
  # rồi in "xem log bên trên" — mà bên trên không có gì, nên một lần sao lưu hỏng không để lại lý do.
  if compose exec -T postgres pg_dump \
        --username=postgres --format=custom --no-password "${db}_db" > "$out"; then
    size=$(du -h "$out" | cut -f1)
    echo "  OK   ${db}_db  ($size)"
    created+=("$out")
  else
    echo "  LOI  ${db}_db  -- xem log ben tren" >&2
    # Xoá file rỗng/dở: giữ lại một bản sao lưu hỏng còn tệ hơn không có bản nào, vì nó làm người
    # ta tưởng là có.
    rm -f "$out"
    failed=1
  fi
done

# Chép ra ngoài máy chủ. Chỉ chép khi MỌI database đều xong: một bộ thiếu nửa nằm trên S3 trông y
# như một bộ đủ, cho tới đúng lúc cần phục hồi cái database bị thiếu.
if [ "$failed" -eq 0 ]; then
  if [ -n "$BACKUP_S3_URI" ]; then
    for file in "${created[@]}"; do
      if aws s3 cp --only-show-errors "$file" "${BACKUP_S3_URI%/}/$(basename "$file")"; then
        echo "  S3   $(basename "$file")"
      else
        echo "  LOI  khong chep duoc $(basename "$file") len $BACKUP_S3_URI" >&2
        failed=1
      fi
    done
  else
    echo "  CANH BAO: chua dat BACKUP_S3_URI — ban sao luu dang nam CUNG O DIA voi database." >&2
  fi
fi

# Dọn bản cũ. CHỈ dọn khi mọi database đều sao lưu xong: xoá bản cũ ngay sau một lần chạy hỏng là
# cách đánh mất cả bản cũ lẫn bản mới trong cùng một đêm. Chép lên S3 hỏng cũng tính là hỏng — bản
# cũ trên đĩa khi đó có thể là bản duy nhất còn nằm ngoài máy chủ ở lần chạy trước.
if [ "$failed" -eq 0 ]; then
  find "$BACKUP_DIR" -name '*_db-*.dump' ! -name 'ledger_db-*' -mtime "+$KEEP_DAYS" -delete
  find "$BACKUP_DIR" -name 'ledger_db-*.dump' -mtime "+$KEEP_DAYS_LEDGER" -delete
  echo "[$(date -Iseconds)] Xong. Da don ban cu hon $KEEP_DAYS ngay (so cai: $KEEP_DAYS_LEDGER)."
else
  echo "[$(date -Iseconds)] CO LOI — KHONG don ban cu." >&2
  exit 1
fi
