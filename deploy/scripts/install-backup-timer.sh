#!/usr/bin/env bash
# Bật lịch sao lưu hằng đêm trên máy chủ. Chạy MỘT lần, dưới `ubuntu` (có sudo không mật khẩu):
#
#   cd /srv/nexaticket && bash deploy/scripts/install-backup-timer.sh
#
# Qua SSM (chạy dưới root, và bằng dash chứ không phải bash):
#
#   sudo -u ubuntu bash -lc 'cd /srv/nexaticket && bash deploy/scripts/install-backup-timer.sh'
#
# Không đụng gì tới container đang chạy, và KHÔNG tự chạy lần sao lưu nào — lần đầu là 03:17 đêm
# nay (giờ Việt Nam). Muốn thử ngay: sudo systemctl start nexaticket-backup
set -euo pipefail
cd "$(dirname "$0")/../.."

if [ "$(id -un)" != ubuntu ]; then
  echo "Chạy dưới ubuntu: sudo -u ubuntu bash $0" >&2
  exit 1
fi

sudo install -m 644 deploy/systemd/nexaticket-backup.service /etc/systemd/system/
sudo install -m 644 deploy/systemd/nexaticket-backup.timer   /etc/systemd/system/

sudo systemctl daemon-reload
sudo systemctl enable --now nexaticket-backup.timer

echo
systemctl list-timers nexaticket-backup.timer --no-pager
echo
echo "Xem lần chạy: journalctl -u nexaticket-backup -e"
echo "Chạy ngay:    sudo systemctl start nexaticket-backup"
if ! grep -qE '^BACKUP_S3_URI=.+' deploy/compose/.env 2>/dev/null; then
  echo
  echo "CHƯA ĐẶT BACKUP_S3_URI trong deploy/compose/.env: bản sao lưu sẽ nằm cùng ổ đĩa với database." >&2
fi
