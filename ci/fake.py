import json,sys,os
from http.server import *
from urllib.parse import *
P=int(sys.argv[1]);H=sys.argv[2] if len(sys.argv)>2 else '127.0.0.1:%d'%P
class S(SimpleHTTPRequestHandler):
    def video(s,f):
        n=os.path.getsize(f);r=s.headers.get('Range');a=0
        if r: a=int(r.split('=')[1].split('-')[0])
        s.send_response(206 if r else 200);s.send_header('Accept-Ranges','bytes');s.send_header('Content-Length',str(n-a))
        if r: s.send_header('Content-Range',f'bytes {a}-{n-1}/{n}')
        s.end_headers()
        with open(f,'rb') as h:
            h.seek(a)
            try:
                
                import time
                slow='902' in s.path or '/902' in s.requestline
                while b:=h.read(8192 if slow else 65536):
                    s.wfile.write(b)
                    if slow: time.sleep(len(b)/(n/600*0.6))
            except OSError: pass
    def log_message(s,*a):pass
    def do_GET(s):
        u=urlparse(s.path);q={k:v[0] for k,v in parse_qs(u.query).items()}
        def out(b,t='application/json'):
            b=b.encode();s.send_response(200);s.send_header('Content-Type',t);s.send_header('Content-Length',str(len(b)));s.end_headers();s.wfile.write(b)
        if u.path=='/get.php': return out('#EXTM3U\n'+''.join(f'#EXTINF:-1 group-title="Groupe {i%4}",Chaine {i}\nhttp://{H}/u1/p1/{i}\n' for i in range(1,41)))
        if u.path=='/short': s.send_response(302);s.send_header('Location','/get.php?username=u1&password=p1');s.end_headers();return
        if u.path=='/mixed.m3u': return out(f'#EXTM3U\n#EXTINF:-1,L\nhttp://{H}/live/u1/p1/1.ts\n#EXTINF:-1 group-title="F",Film X\nhttp://{H}/movie/u1/p1/5.mkv\n#EXTINF:-1 group-title="S",Ma Serie S01 E01\nhttp://{H}/series/u1/p1/6.mkv\n#EXTINF:-1 group-title="S",Ma Serie S01E02 Titre\nhttp://{H}/series/u1/p1/7.mkv\n')
        if u.path=='/player_api.php':
            if q.get('username')!='u1' or q.get('password')!='p1': return out('{"user_info":{"auth":0}}')
            a=q['action']
            if a=='get_vod_categories': return out('[{"category_id":"1","category_name":"Action \\"HD\\"","parent_id":0}]')
            if a=='get_vod_streams': return out(json.dumps([
 {"name":"Zoo ancien","stream_id":901,"rating":"8.4","added":"1600000000","category_id":"1","container_extension":"mp4","releaseDate":"1995-02-01"},
 {"name":"Film Deux, suite (2021)","stream_id":"902","rating":6.1,"added":"1700000000","category_id":1,"container_extension":"mkv"},
 {"name":"Étoile filante au titre vraiment interminable pour vérifier que la note reste toujours visible au bout de la ligne","stream_id":903,"rating":"","rating_5based":2,"added":"1650000000","category_id":"1","year":"2010"},
 {"name":"Sans infos","stream_id":904,"rating":None,"added":None,"category_id":"1"},
 {"name":"Film X","stream_id":5,"rating":"7","added":"1690000000","category_id":"1"}]))
            if a=='get_series_categories': return out('[{"category_id":"7","category_name":"Drames"}]')
            if a=='get_series': return out('[{"name":"Serie Alpha","series_id":31,"rating":"9","last_modified":"1600000000","releaseDate":"2015-01-02","category_id":"7","backdrop_path":["x"]},{"name":"Ma Serie","rating":"5.5","last_modified":"1710000000","releaseDate":"2019","series_id":33},{"name":"Serie Beta","series_id":32,"category_id":"7"}]')
            if a=='get_series_info':
                e=lambda n:{"id":str(500+n),"episode_num":n,"title":f"Alpha ep {n}","container_extension":"mp4","season":1,"info":{"duration":"1"}}
                return out(json.dumps({"seasons":[],"info":{"name":"x"},"episodes":{"1":[e(1),e(2)]} if q['series_id']=='31' else [[e(3)]]}))
        if os.path.exists('v.mp4') and (u.path.startswith(('/u1/','/movie/','/series/','/live/'))): 
            return s.video('v.mp4' if u.path.startswith(('/u1/','/live/')) else 'v.mkv')
        s.send_error(404)
ThreadingHTTPServer(('0.0.0.0',P),S).serve_forever()
