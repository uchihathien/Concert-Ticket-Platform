#!/bin/sh
# Chờ management API của RabbitMQ sẵn sàng rồi áp topology — dùng cho container init một lần của
# Dokploy (deploy/compose/dokploy.yml, service `rabbitmq-topology`).
#
# VÌ SAO CẦN RIÊNG FILE NÀY thay vì gọi thẳng deploy/scripts/apply-topology.sh: script đó tìm IP
# của container rabbitmq bằng `docker inspect` trên socket của HOST — một container khác trong
# cùng network không có quyền đó (và cũng không cần: DNS nội bộ compose đã phân giải `rabbitmq`
# thành đúng IP). Chỉ còn lại phần CHỜ management API (cổng 15672 mở sau cổng AMQP vài giây) + gọi
# scripts/apply-rabbitmq-topology.sh — hai việc này không phụ thuộc docker.sock.
set -eu

HOST=rabbitmq:15672
USER="${RABBITMQ_USER:?thieu RABBITMQ_USER}"
PASS="${RABBITMQ_PASSWORD:?thieu RABBITMQ_PASSWORD}"

for i in $(seq 1 30); do
  if curl -fsS -o /dev/null -u "$USER:$PASS" "http://$HOST/api/overview" 2>/dev/null; then
    break
  fi
  if [ "$i" = 30 ]; then
    echo "Management API o $HOST khong tra loi sau 60s." >&2
    exit 1
  fi
  sleep 2
done

exec bash scripts/apply-rabbitmq-topology.sh "$HOST" "$USER" "$PASS"
