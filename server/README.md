# 自托管同步服务

生产运行仅需 Python 3.10+ 标准库。服务提供最新监测状态、远程提醒队列和 SQLite 采摘历史；网页为远程查看界面。
当前服务端包含0.12.3的备注字段支持，兼容本仓库0.12.5客户端。

## 新服务器

1. 将本目录内容放到 `/opt/starflower-sync`，创建 `farm-sync` 系统用户及 `/var/lib/starflower-sync` 数据目录。
2. 生成服务器专用配置；命令不会打印访问码，也不会覆盖已有文件：

   ```sh
   sudo python3 /opt/starflower-sync/server.py --config /etc/starflower-sync.json --init-config
   ```

3. 编辑生成的配置，将 `public_host` 设为自己的公网域名或IP，调整监听端口、证书及数据目录。`read_token` 和 `write_token` 已分别随机生成，请妥善保存并限制配置文件访问权限。
4. 为自己的域名或IP配置可信 TLS 证书，将完整证书链和私钥放到配置中的路径。确保服务用户能读取配置与证书，能写数据目录；不要让配置和私钥公开可读。仓库不提供生产证书或自动签发账号。
5. 验证配置并安装 systemd 单元：

   ```sh
   sudo python3 /opt/starflower-sync/server.py --config /etc/starflower-sync.json --check
   sudo install -m 0644 /opt/starflower-sync/deploy/starflower-sync.service /etc/systemd/system/
   sudo systemctl daemon-reload
   sudo systemctl enable --now starflower-sync
   sudo systemctl status starflower-sync
   ```

6. 按所选端口配置防火墙。平板填写 HTTPS 地址及上传码（`write_token`），手机填写同一地址及查看码（`read_token`）。

`--check` 校验配置结构，不代表证书路径或监听端口一定可用；启动后还应检查服务日志及 HTTPS `/health`。
不使用 systemd 时可直接运行 `python3 server.py --config /path/to/starflower-sync.json`。
公网监听要求 TLS；仅监听回环地址时可将证书字段清空用于本机开发。

## 维护

`state_dir` 下保存监测状态和采摘数据库，请定期使用 SQLite 在线备份方式备份历史库。
`deploy/upgrade-history.sh` 用于采用上述既有目录结构的升级，会备份并保留原配置及历史数据。
证书续期单元依赖服务器自行安装的签发工具和现有目录，部署前需检查路径。
历史记录包含全局唯一果实编号、设备与植株身份、重量、采摘时间、结果和备注；变更、冲突与删除同步由服务端统一管理。

## 测试

在仓库根目录执行：

```sh
python -m pip install -r server/requirements-dev.txt
python -m unittest discover -s server/tests -p "test_*.py"
```

测试自行生成临时 localhost TLS 证书和合成数据，不连接真实农场服务器。
