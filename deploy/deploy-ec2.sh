#!/usr/bin/env bash
# SSM chạy file này trên EC2. Tham số đầu tiên là commit SHA do GitHub gửi.
set -euo pipefail
revision=${1:?Missing commit SHA}
[[ "$revision" =~ ^[0-9a-f]{40}$ ]] || exit 2
cd /home/ec2-user/crm-ec2

# Khóa trên máy chủ vẫn có hiệu lực nếu runner mất kết nối với SSM.
exec 9>.deploy.lock
flock -w 30 9 || { echo "Another deployment is running" >&2; exit 1; }

compose=(docker compose -p crm-ec2 -f docker-compose.yml -f compose.ec2.yml)
image="ghcr.io/nguyenchien536/korean-pathway-crm:sha-$revision"

# Kiểm tra bản đang chạy trước để có điểm khôi phục.
check_health() {
  curl -fsS --max-time 10 http://127.0.0.1:18081/crm-korean/actuator/health |
    grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'
}

start_backend() {
  "${compose[@]}" up -d --no-deps --no-build --pull never --wait --wait-timeout 240 backend
}

check_health
current_id=$("${compose[@]}" ps -q backend)
current_image=$(docker inspect --format '{{.Config.Image}}' "$current_id")
echo "Current backend: $current_image"
"${compose[@]}" config --images backend | grep -Fx "$current_image"

# Tải trước, kiểm tra nhãn commit do publish-image gắn vào image.
timeout 180 docker pull "$image"
label=$(docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$image")
[[ "$label" == "$revision" ]] || { echo "Wrong image revision" >&2; exit 1; }
expected_id=$(docker image inspect --format '{{.Id}}' "$image")

# Chỉ thay dòng image của backend trong file override đã tạo lúc deploy thủ công.
cp compose.ec2.yml compose.ec2.yml.previous
candidate=$(mktemp ./compose.ec2.XXXXXX)
trap 'rm -f "$candidate"' EXIT
awk -v old="$current_image" -v new="$image" '
  $1 == "image:" && $2 == old { sub(/image:.*/, "image: " new) }
  { print }
' compose.ec2.yml > "$candidate"
docker compose -p crm-ec2 -f docker-compose.yml -f "$candidate" config --images backend |
  grep -Fx "$image"
chmod --reference=compose.ec2.yml "$candidate"
chown --reference=compose.ec2.yml "$candidate"
mv "$candidate" compose.ec2.yml

# Nếu Docker chạy sai image hoặc health check thất bại, quay lại cấu hình trước.
if start_backend && check_health &&
   new_id=$("${compose[@]}" ps -q backend) &&
   [[ "$(docker inspect --format '{{.Image}}' "$new_id")" == "$expected_id" ]]; then
  echo "Healthy backend: $image"
  exit 0
fi

echo "Deployment failed. Restoring $current_image" >&2
cp compose.ec2.yml.previous compose.ec2.yml
if start_backend && check_health; then
  echo "Previous backend restored" >&2
else
  echo "Rollback failed. Inspect backend logs on EC2" >&2
fi
exit 1
