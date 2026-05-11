import sqlite3, os

# The main content DB (7.84 GB)
src = r"D:\MedOS\data\uptodate\utdasset_decrypted.sqlite"
dst = r"D:\MedOS\data\uptodate\utdasset_decrypted_vacuumed.sqlite"

if os.path.exists(dst):
    os.remove(dst)

print(f"Starting VACUUM INTO on {os.path.getsize(src)/1024/1024/1024:.2f}GB file...")
conn = sqlite3.connect(src)
conn.execute("PRAGMA page_size=8192")
conn.execute(f'VACUUM INTO "{dst}"')
conn.close()

src_gb = os.path.getsize(src) / 1024 / 1024 / 1024
dst_gb = os.path.getsize(dst) / 1024 / 1024 / 1024
print(f"Done: {src_gb:.2f}GB -> {dst_gb:.2f}GB")

# Verify
conn2 = sqlite3.connect(dst)
ps = conn2.execute("PRAGMA page_size").fetchone()[0]
ic = conn2.execute("PRAGMA integrity_check").fetchone()[0]
count = conn2.execute("SELECT COUNT(*) FROM topic_content").fetchone()[0]
print(f"page_size={ps}, integrity={ic}, rows={count}")
conn2.close()
