# syntax=docker/dockerfile:1
# Bake ClickHouse plugin at image build time (GF_INSTALL_PLUGINS needs egress at container start).
FROM grafana/grafana:11.5.2
USER root
RUN grafana-cli plugins install grafana-clickhouse-datasource
USER grafana
