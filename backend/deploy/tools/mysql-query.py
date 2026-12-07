"""E2E 脚本的只读 SQL 执行器（pymysql）。

用法：python mysql-query.py <database> <sql>
输出：每行以制表符分隔（NULL 输出空串），供 PowerShell 脚本断言。
"""
import os
import sys

import pymysql


def main() -> int:
    if len(sys.argv) < 3:
        print("usage: mysql-query.py <database> <sql>", file=sys.stderr)
        return 2
    database = sys.argv[1]
    sql = sys.argv[2]
    connection = pymysql.connect(
        host=os.environ.get("MYSQL_HOST", "127.0.0.1"),
        port=int(os.environ.get("MYSQL_PORT", "3306")),
        user=os.environ.get("MYSQL_USER", "root"),
        password=os.environ.get("MYSQL_PASSWORD", "root_dev"),
        database=database,
        charset="utf8mb4",
        autocommit=True,
    )
    try:
        with connection.cursor() as cursor:
            cursor.execute(sql)
            for row in cursor.fetchall():
                print("\t".join("" if value is None else str(value) for value in row))
    finally:
        connection.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
