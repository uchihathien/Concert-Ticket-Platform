# Dịch vụ dự báo bán hết vé (du_bao_api.py) — web-admin gọi qua route /api/du-bao.
# Chỉ cần mô hình đã huấn luyện trong models/ (train.py tạo ra), không cần dữ liệu Ticketbox thô.
FROM python:3.12-slim
# LightGBM cần OpenMP lúc chạy.
RUN apt-get update && apt-get install -y --no-install-recommends libgomp1 && rm -rf /var/lib/apt/lists/*
RUN pip install --no-cache-dir lightgbm==4.5.0 numpy==2.0.2
WORKDIR /app
COPY tb_reader.py train.py du_bao_api.py ./
COPY models/ models/
USER nobody
EXPOSE 8765
CMD ["python", "-u", "du_bao_api.py", "--host", "0.0.0.0"]
