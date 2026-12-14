#!/usr/bin/env bash
# Nạp các sự kiện đã cào từ Ticketbox vào NexaTicket đang chạy trên máy này.
#
# Dùng sau khi clone/pull repo và đã bật hệ thống (gateway :8080, Keycloak :8081):
#
#     ./scripts/ticketbox/nap-du-lieu.sh
#
# Không cần cào lại: dữ liệu thô (data/events.json) và ảnh bìa (data/images-normalized/) có sẵn
# trong repo. Script chuẩn hoá lại — ngày diễn đã qua được dời sang tuần tới tính theo hôm nay —
# rồi nhập qua API. Chạy lại không tạo trùng (nhớ theo data/imported.json, file này chỉ nằm trên
# máy của bạn, không lên git).
set -euo pipefail
cd "$(dirname "$0")"

if [ ! -x .venv/bin/python ]; then
  echo "== Tạo môi trường Python (.venv)"
  python3 -m venv .venv
  # Chỉ hai thư viện cho bước chuẩn hoá + nhập; playwright chỉ cần khi cào lại.
  .venv/bin/pip install --quiet "Pillow==11.0.0" "requests==2.32.3"
fi

echo "== Chuẩn hoá data/events.json"
.venv/bin/python normalize.py

echo "== Nhập vào NexaTicket"
.venv/bin/python import_events.py

echo "Xong. Mở http://localhost:3000 để xem các sự kiện."
