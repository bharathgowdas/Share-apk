FROM node:20-alpine
WORKDIR /app
COPY package.json server.js ./
RUN mkdir -p /app/data
ENV PORT=3000
ENV DATA_DIR=/app/data
EXPOSE 3000
CMD ["node", "server.js"]
