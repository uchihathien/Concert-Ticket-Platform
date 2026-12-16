# Keycloak production kèm sẵn theme NexaTicket.
#
# Vì sao không bind-mount `../keycloak/themes` như trước: mỗi lần deploy, Dokploy xoá rồi clone lại
# repo. Container keycloak không đổi cấu hình nên không được tạo lại, và bind mount của nó vẫn trỏ
# vào thư mục đã bị xoá: Keycloak không còn thấy template.ftl, trang đăng nhập rơi về giao diện mặc
# định cho tới khi ai đó restart container. Chép theme vào image thì không còn phụ thuộc thư mục clone;
# theme đổi thì image đổi và compose tự tạo lại container.
#
# Bối cảnh build là gốc repo (giống các service khác trong deploy/compose/dokploy.yml).
FROM quay.io/keycloak/keycloak:26.0
COPY deploy/keycloak/themes /opt/keycloak/themes
