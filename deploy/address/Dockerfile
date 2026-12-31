# The address two servers share (compose profile "address"): keepalived moves it to the machine that
# works, dnsmasq answers the battery's names on it. Settings: see docker-compose.yml.
FROM alpine:3.23
RUN apk add --no-cache curl dnsmasq iproute2 keepalived
COPY start.sh check.sh /
CMD ["/start.sh"]
