# =====================================================================
# frontend-v2 生产构建与 Nginx 托管镜像（M8 全栈编排）
# =====================================================================
FROM node:20-alpine AS builder
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:alpine AS runtime
COPY nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80
HEALTHCHECK --interval=15s --timeout=3s --retries=5 \
  CMD wget -qO- http://127.0.0.1:80/healthz || exit 1

FROM runtime AS ci
COPY dist /usr/share/nginx/html

FROM runtime AS local
COPY --from=builder /app/dist /usr/share/nginx/html
