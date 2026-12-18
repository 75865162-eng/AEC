#!/usr/bin/env python3
"""AEC 云电脑 -> 生产服务器 传输/执行封装（paramiko）。

设计原则（对齐 aec-memory 凭据红线）：
  - 凭据只从环境变量读取，不写入脚本、不落盘到仓库、不回显明文；
  - 由 cloud-deliver.sh 从 /opt/aec/config/ssh.env（600）注入环境变量；
  - 本脚本不修改服务器任何配置，只做上传与远程命令执行。

环境变量:
  AEC_SSH_HOST   服务器 IP（默认 43.143.28.153）
  AEC_SSH_USER   登录用户（默认 ubuntu）
  AEC_SSH_PASS   登录密码（必填）
  AEC_SSH_PORT   SSH 端口（默认 22）
  AEC_SSH_TIMEOUT 连接超时秒（默认 15）

子命令:
  test                       测试 SSH 连通性，成功打印 OK
  put <local> <remote>       上传文件；自动创建远程父目录
  run <command>              远程执行命令；透传 stdout/stderr 与退出码
"""
import os
import sys
import stat

try:
    import paramiko
except ImportError:
    sys.stderr.write("[FATAL] 缺少 paramiko：pip3 install paramiko --break-system-packages\n")
    sys.exit(2)

HOST = os.environ.get("AEC_SSH_HOST", "43.143.28.153")
USER = os.environ.get("AEC_SSH_USER", "ubuntu")
PORT = int(os.environ.get("AEC_SSH_PORT", "22"))
TIMEOUT = int(os.environ.get("AEC_SSH_TIMEOUT", "15"))
PASS = os.environ.get("AEC_SSH_PASS", "")


def fail(msg):
    sys.stderr.write("[FATAL] %s\n" % msg)
    sys.exit(1)


def connect():
    if not PASS:
        fail("AEC_SSH_PASS 未设置（由 cloud-deliver.sh 从受控文件注入）")
    cli = paramiko.SSHClient()
    cli.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    try:
        cli.connect(HOST, port=PORT, username=USER, password=PASS,
                    timeout=TIMEOUT, allow_agent=False, look_for_keys=False)
    except Exception as e:
        fail("SSH 连接 %s@%s:%s 失败: %s" % (USER, HOST, PORT, e))
    return cli


def mask(line):
    """避免命令里携带的口令/PAT 被日志回显。"""
    for key in ("AEC_SSH_PASS", "PASSWORD", "PAT", "access-token"):
        if key in line:
            return "<masked>"
    return line


def main():
    if len(sys.argv) < 2:
        sys.stderr.write(__doc__)
        sys.exit(2)
    cmd = sys.argv[1]
    cli = connect()
    try:
        if cmd == "test":
            print("OK %s@%s:%s" % (USER, HOST, PORT))
            return 0
        if cmd == "run":
            if len(sys.argv) < 3:
                fail("run 需要远程命令参数")
            remote = " ".join(sys.argv[2:])
            chan = cli.get_transport().open_session()
            chan.settimeout(None)
            chan.exec_command(remote)
            out = chan.makefile("r")
            err = chan.makefile_stderr("r")
            for chunk in iter(lambda: out.readline(), ""):
                sys.stdout.write(mask(chunk))
            for chunk in iter(lambda: err.readline(), ""):
                sys.stderr.write(mask(chunk))
            rc = chan.recv_exit_status()
            return rc
        if cmd == "put":
            if len(sys.argv) != 4:
                fail("用法: ssh_run.py put <local> <remote>")
            local, remote = sys.argv[2], sys.argv[3]
            if not os.path.isfile(local):
                fail("本地文件不存在: %s" % local)
            rdir = os.path.dirname(remote)
            sftp = cli.open_sftp()
            if rdir:
                try:
                    sftp.stat(rdir)
                except IOError:
                    # 逐级建父目录
                    parts = [p for p in rdir.split("/") if p]
                    cur = ""
                    for p in parts:
                        cur += "/" + p
                        try:
                            sftp.stat(cur)
                        except IOError:
                            sftp.mkdir(cur)
            sftp.put(local, remote)
            size = sftp.stat(remote).st_size
            sftp.close()
            print("PUT %s -> %s (%d bytes)" % (os.path.basename(local), remote, size))
            return 0
        fail("未知子命令: %s" % cmd)
    finally:
        cli.close()


if __name__ == "__main__":
    sys.exit(main())
