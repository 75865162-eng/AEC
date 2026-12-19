import os, shlex, sys
from ssh_run import connect

# 凭据全部从环境变量读取：AEC_SSH_HOST/AEC_SSH_USER/AEC_SSH_PORT/AEC_SSH_PASS 见 ssh_run.py
mysql_pw = os.environ.get('MYSQL_ROOT_PASSWORD')
if not mysql_pw:
    raise SystemExit('缺少环境变量 MYSQL_ROOT_PASSWORD（可 source /opt/aec/config/db.env）')

c = connect()
query = sys.argv[1] if len(sys.argv) > 1 else "SELECT 1"
cmd = ("sudo docker exec -e MYSQL_PWD=%s wm-p0-mysql mysql -uroot -D db_amazon -e %s 2>&1"
       % (shlex.quote(mysql_pw), shlex.quote(query)))
i, o, e = c.exec_command(cmd, timeout=40)
print(o.read().decode(errors='ignore'))
err = e.read().decode(errors='ignore')
if err.strip(): print('ERR:', err[:300])
c.close()
