# 买家前台 H5：Node 构建 → Nginx 静态托管
FROM node:22-alpine AS build
WORKDIR /app
COPY yichen-mall-app-ui/package.json yichen-mall-app-ui/package-lock.json ./
RUN npm ci
COPY yichen-mall-app-ui/ ./
RUN npm run build

FROM nginx:alpine
COPY --from=build /app/dist /usr/share/nginx/html
COPY docker/nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80
