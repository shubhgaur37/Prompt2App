FROM node:20-alpine
WORKDIR /app
# Install the exact dependency versions from the committed lockfile.
COPY package.json package-lock.json ./
RUN npm ci --omit=dev
COPY index.js preview-errors.js ./
EXPOSE 80
CMD ["node", "index.js"]
