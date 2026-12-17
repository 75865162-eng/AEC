#!/usr/bin/env bash
# AEC 主机防火墙（幂等）：仅允许 22/80/443/8080 对外，其余入站仅限本机/Docker网段/内网
set -e
iptables -N AEC-INPUT 2>/dev/null || true
iptables -F AEC-INPUT
iptables -A AEC-INPUT -m conntrack --ctstate RELATED,ESTABLISHED -j ACCEPT
iptables -A AEC-INPUT -i lo -j ACCEPT
iptables -A AEC-INPUT -s 172.16.0.0/12 -j ACCEPT
iptables -A AEC-INPUT -s 10.0.0.0/22 -j ACCEPT
iptables -A AEC-INPUT -p icmp -j ACCEPT
iptables -A AEC-INPUT -p tcp -m multiport --dports 22,80,443,8080 -j ACCEPT
iptables -A AEC-INPUT -j DROP
if ! iptables -C INPUT -j AEC-INPUT 2>/dev/null; then
  iptables -I INPUT 2 -j AEC-INPUT
fi

# Docker published 端口（DNAT 走 FORWARD，不走 INPUT）：禁止非本机/内网访问 MySQL/Redis/Nacos
iptables -N AEC-DOCKER 2>/dev/null || true
iptables -F AEC-DOCKER
iptables -A AEC-DOCKER -m conntrack --ctstate RELATED,ESTABLISHED -j ACCEPT
iptables -A AEC-DOCKER -s 172.16.0.0/12 -j ACCEPT
iptables -A AEC-DOCKER -s 10.0.0.0/22 -j ACCEPT
iptables -A AEC-DOCKER -p tcp -m multiport --dports 3306,6379,8848,9848,9849 -j DROP
if ! iptables -C DOCKER-USER -j AEC-DOCKER 2>/dev/null; then
  iptables -I DOCKER-USER 1 -j AEC-DOCKER
fi
