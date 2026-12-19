import os
import tempfile

os.environ.setdefault('BT_DATA_DIR', tempfile.mkdtemp(prefix='bt-seerr-test-'))

import gzip
import json

import httpx
import pytest
from fastapi.testclient import TestClient
from sqlmodel import select

from bt.db import drop_kv, init_db, session
from bt.jellyfin import imdb, seerr
from bt.jellyfin.models import JellyfinLink
from bt.main import app

KEY = 'seerr-secret-key'


class FakeSeerr:
    def __init__(self):
        self.calls: list[httpx.Request] = []
        self.requests: list[dict] = []
        self.ratings_down = False

    def __call__(self, req: httpx.Request) -> httpx.Response:
        self.calls.append(req)
        p, q = req.url.path.removeprefix('/api/v1'), dict(req.url.params)
        if p == '/status':
            return httpx.Response(200, json={'version': '2.5.0'})
        if req.headers.get('x-api-key') != KEY:
            return httpx.Response(401)
        if p == '/auth/me':
            return httpx.Response(200, json={'id': 1})
        if p == '/search':
            return httpx.Response(200, json={'results': [
                {'id': 603, 'mediaType': 'movie', 'title': 'The Matrix', 'releaseDate': '1999-03-30', 'posterPath': '/m.jpg',
                 'mediaInfo': {'status': 5, 'jellyfinMediaId': 'a' * 32}},
                {'id': 1399, 'mediaType': 'tv', 'name': 'Game of Thrones', 'firstAirDate': '2011-04-17'},
                {'id': 6384, 'mediaType': 'person', 'name': 'Keanu Reeves', 'profilePath': '/k.jpg',
                 'knownFor': [{'id': 603, 'mediaType': 'movie', 'title': 'The Matrix'}]},
            ]})
        if p == '/discover/movies':
            assert 'primaryReleaseDateGte' in q
            return httpx.Response(200, json={'results': [{'id': 1, 'title': 'New One', 'releaseDate': '2026-11-01',
                                                          'posterPath': '/evil/../x.jpg'}], 'totalPages': 3})
        if p.endswith(('/ratingscombined', '/ratings')) and self.ratings_down:
            return httpx.Response(500)
        if p == '/movie/603/ratingscombined':
            return httpx.Response(200, json={
                'rt': {'title': 'The Matrix', 'year': 1999, 'url': 'https://www.rottentomatoes.com/m/matrix',
                       'criticsScore': 83, 'criticsRating': 'Certified Fresh', 'audienceScore': 85, 'audienceRating': 'Upright'},
                'imdb': {'title': 'The Matrix', 'url': 'https://www.imdb.com/title/tt0133093', 'criticsScore': 8.7}})
        if p == '/tv/1399/ratings':
            return httpx.Response(200, json={'title': 'Game of Thrones', 'year': 2011, 'url': 'https://www.rottentomatoes.com/tv/got',
                                             'criticsScore': 89, 'criticsRating': 'Fresh', 'audienceScore': 'n/a'})
        if p == '/movie/603':
            return httpx.Response(200, json={
                'id': 603, 'title': 'The Matrix', 'releaseDate': '1999-03-30', 'runtime': 136, 'genres': [{'name': 'Action'}],
                'credits': {'cast': [{'id': 6384, 'name': 'Keanu Reeves', 'character': 'Neo'}],
                            'crew': [{'job': 'Director', 'name': 'Lana Wachowski'}, {'job': 'Director', 'name': 'Lilly Wachowski'}]},
                'relatedVideos': [{'site': 'YouTube', 'type': 'Trailer', 'key': 'vKQi3bBA1y8'}],
                'releases': {'results': [{'iso_3166_1': 'US', 'release_dates': [{'certification': 'R'}]}]}})
        if p == '/tv/1399':
            return httpx.Response(200, json={'id': 1399, 'name': 'Game of Thrones', 'externalIds': {'imdbId': 'tt0944947'}, 'seasons': [
                {'seasonNumber': 0, 'name': 'Specials'}, {'seasonNumber': 1, 'episodeCount': 10}],
                'mediaInfo': {'status': 4, 'seasons': [{'seasonNumber': 1, 'status': 5}]}})
        if p == '/person/6384':
            return httpx.Response(200, json={'id': 6384, 'name': 'Keanu Reeves', 'biography': 'Actor.', 'birthday': '1964-09-02'})
        if p == '/person/6384/combined_credits':
            return httpx.Response(200, json={'cast': [
                {'id': 603, 'mediaType': 'movie', 'title': 'The Matrix', 'popularity': 50},
                {'id': 245891, 'mediaType': 'movie', 'title': 'John Wick', 'popularity': 80}], 'crew': []})
        if p == '/user':
            return httpx.Response(200, json={'results': [{'id': 7, 'jellyfinUserId': 'U1'}]})
        if p == '/request' and req.method == 'POST':
            body = json.loads(req.content)
            self.requests.append(body)
            return httpx.Response(201, json={'id': 1, 'media': {'status': 2}})
        return httpx.Response(404)


@pytest.fixture
def fake(monkeypatch):
    f = FakeSeerr()
    monkeypatch.setattr(seerr, 'transport', httpx.MockTransport(f))
    init_db()
    drop_kv(seerr.CONFIG_KEY)
    seerr.clear_cache()
    with session() as s:
        for row in s.exec(select(JellyfinLink)).all():
            s.delete(row)
        s.commit()
    yield f
    drop_kv(seerr.CONFIG_KEY)
    seerr.clear_cache()


def test_config_search_detail_request(fake):
    with TestClient(app) as c:
        assert c.get('/api/jellyfin/seerr/status').json()['configured'] is False
        assert c.get('/api/jellyfin/seerr/search', params={'q': 'matrix'}).status_code == 409
        assert c.put('/api/jellyfin/seerr/config', json={'url': 'seerr.lan:5055', 'api_key': 'wrong'}).status_code == 502
        r = c.put('/api/jellyfin/seerr/config', json={'url': 'seerr.lan:5055', 'api_key': KEY})
        assert r.status_code == 200 and KEY not in r.text
        cfg = c.get('/api/jellyfin/seerr/config').json()
        assert cfg == {'url': 'http://seerr.lan:5055', 'has_key': True}
        # Blank key on save keeps the stored one.
        assert c.put('/api/jellyfin/seerr/config', json={'url': 'seerr.lan:5055', 'api_key': ''}).status_code == 200

        s = c.get('/api/jellyfin/seerr/search', params={'q': 'matrix'}).json()
        assert [t['title'] for t in s['titles']] == ['The Matrix', 'Game of Thrones']
        m = s['titles'][0]
        assert m['status'] == 'available' and m['jellyfin_id'] == 'a' * 32 and m['year'] == 1999
        assert m['poster'] == '/api/jellyfin/seerr/img/w342/m.jpg'
        assert s['people'][0]['known_for'] == ['The Matrix']

        row = c.get('/api/jellyfin/seerr/discover/new_digital').json()
        assert row['items'][0]['poster'] is None  # path traversal rejected
        assert c.get('/api/jellyfin/seerr/discover/nope').status_code == 404

        d = c.get('/api/jellyfin/seerr/title/movie/603').json()
        assert d['cast'][0]['role'] == 'Neo' and d['official_rating'] == 'R' and d['trailer_key'] == 'vKQi3bBA1y8'
        assert d['crew'][0] == {'role': 'Director', 'names': 'Lana Wachowski, Lilly Wachowski'}
        tv = c.get('/api/jellyfin/seerr/title/tv/1399').json()
        assert tv['status'] == 'partial' and tv['seasons'] == [
            {'number': 1, 'name': 'Season 1', 'episodes': 10, 'date': None, 'status': 'available'}]

        p = c.get('/api/jellyfin/seerr/person/6384').json()
        assert [t['title'] for t in p['cast']] == ['John Wick', 'The Matrix']
        assert c.get('/api/jellyfin/seerr/person-by-name', params={'name': 'keanu reeves'}).json() == {'id': 6384}

        with session() as sess:
            sess.add(JellyfinLink(profile_id=1, user_id='u1', token='t'))
            sess.commit()
        r = c.post('/api/jellyfin/seerr/request', json={'media_type': 'tv', 'tmdb_id': 1399, 'seasons': [2, 0, 2]})
        assert r.json() == {'ok': True, 'status': 'requested'}
        assert fake.requests[-1] == {'mediaType': 'tv', 'mediaId': 1399, 'seasons': [2], 'userId': 7}
        c.post('/api/jellyfin/seerr/request', json={'media_type': 'movie', 'tmdb_id': 603})
        assert fake.requests[-1] == {'mediaType': 'movie', 'mediaId': 603, 'userId': 7}
        assert c.post('/api/jellyfin/seerr/request', json={'media_type': 'book', 'tmdb_id': 1}).status_code == 422

        assert c.get('/api/jellyfin/seerr/img/w342/..%2Fx.jpg').status_code == 404
        assert c.get('/api/jellyfin/seerr/img/huge/x.jpg').status_code == 404


MATRIX_RATINGS = {'rt_critics': 83, 'rt_critics_label': 'Certified Fresh', 'rt_audience': 85, 'rt_audience_label': 'Upright',
                  'rt_url': 'https://www.rottentomatoes.com/m/matrix', 'imdb': 8.7, 'imdb_url': 'https://www.imdb.com/title/tt0133093'}


def _ratings_calls(fake):
    return [r.url.path for r in fake.calls if r.url.path.endswith(('/ratingscombined', '/ratings'))]


def test_title_detail_adds_cached_rotten_tomatoes_and_imdb(fake):
    with TestClient(app) as c:
        assert c.put('/api/jellyfin/seerr/config', json={'url': 'seerr.lan:5055', 'api_key': KEY}).status_code == 200
        assert c.get('/api/jellyfin/seerr/title/movie/603').json()['external_ratings'] == MATRIX_RATINGS
        tv = c.get('/api/jellyfin/seerr/title/tv/1399').json()['external_ratings']
        # TV gets Rotten Tomatoes only; a junk audience score is dropped, not shown.
        assert tv == {'rt_critics': 89, 'rt_critics_label': 'Fresh', 'rt_audience': None, 'rt_audience_label': None,
                      'rt_url': 'https://www.rottentomatoes.com/tv/got', 'imdb': None, 'imdb_url': None}
        # The title itself is re-read after a minute; the ratings stay cached.
        seerr._cache.pop('t:movie:603:None')
        c.get('/api/jellyfin/seerr/title/movie/603')
        assert _ratings_calls(fake) == ['/api/v1/movie/603/ratingscombined', '/api/v1/tv/1399/ratings']


def test_ratings_missing_is_cached_but_an_outage_is_not(fake):
    with TestClient(app) as c:
        c.put('/api/jellyfin/seerr/config', json={'url': 'seerr.lan:5055', 'api_key': KEY})
        assert seerr.external_ratings('movie', 1) is None  # Seerr 404s titles it has no ratings for
        assert seerr.external_ratings('movie', 1) is None
        assert _ratings_calls(fake) == ['/api/v1/movie/1/ratingscombined']
        fake.ratings_down = True
        assert c.get('/api/jellyfin/seerr/title/movie/603').json()['external_ratings'] is None
        fake.ratings_down = False
        n = len(_ratings_calls(fake))
        assert c.get('/api/jellyfin/seerr/title/movie/603').json()['external_ratings'] is None  # backing off
        assert len(_ratings_calls(fake)) == n
        seerr._ratings_down_until = 0.0
        assert c.get('/api/jellyfin/seerr/title/movie/603').json()['external_ratings'] == MATRIX_RATINGS
        assert seerr.external_ratings('movie', None) is None and seerr.external_ratings('person', 603) is None


def test_ratings_are_skipped_when_seerr_is_not_set_up(fake):
    assert seerr.external_ratings('movie', 603) is None
    assert fake.calls == []


def test_library_detail_gets_ratings_by_tmdb_id(fake, monkeypatch):
    from bt.jellyfin import client as jf
    from test_jellyfin import FakeJellyfin, MOVIE, EP1, StreamingMock, _setup
    jfake = FakeJellyfin()
    monkeypatch.setattr(jf, 'transport', httpx.MockTransport(jfake))
    monkeypatch.setattr(jf, 'async_transport', StreamingMock(jfake))
    jf._aclients.clear()
    drop_kv(jf.CONFIG_KEY)
    try:
        with TestClient(app) as c:
            _setup(c)
            assert c.get(f'/api/jellyfin/items/{MOVIE}').json()['external_ratings'] is None  # Seerr not set up
            c.put('/api/jellyfin/seerr/config', json={'url': 'seerr.lan:5055', 'api_key': KEY})
            d = c.get(f'/api/jellyfin/items/{MOVIE}').json()
            assert d['tmdb_id'] == 603 and d['external_ratings'] == MATRIX_RATINGS and d['critic_rating'] == 82
            assert 'external_ratings' not in c.get(f'/api/jellyfin/items/{EP1}').json()
    finally:
        jf._aclients.clear()
        drop_kv(jf.CONFIG_KEY)


# ---------------------------------------------------------------- IMDb dataset (bt/jellyfin/imdb.py)

DATASET = ('tconst\taverageRating\tnumVotes\n'
           'tt0944947\t9.2\t2400000\n'
           'tt0133093\t8.7\t2200000\n'
           'tt0000001\tnope\t5\n'
           'junk line\n')


class FakeImdb:
    def __init__(self):
        self.calls = 0
        self.body = DATASET
        self.status = 200

    def __call__(self, req: httpx.Request) -> httpx.Response:
        assert str(req.url) == imdb.URL
        self.calls += 1
        return httpx.Response(self.status, content=gzip.compress(self.body.encode()))


@pytest.fixture
def imdb_fake(monkeypatch):
    f = FakeImdb()
    monkeypatch.setenv('BT_IMDB', '1')
    monkeypatch.setattr(imdb, 'transport', httpx.MockTransport(f))
    monkeypatch.setattr(imdb, 'MIN_ROWS', 2)
    monkeypatch.setattr(imdb, '_failed_at', 0.0)
    imdb.path().unlink(missing_ok=True)
    yield f
    if imdb._worker:
        imdb._worker.join(5)
    imdb.path().unlink(missing_ok=True)


def _wait_for_imdb():
    assert imdb._worker is not None
    imdb._worker.join(5)
    assert not imdb._worker.is_alive()


def test_imdb_dataset_downloads_in_the_background_and_answers_by_id(imdb_fake):
    assert imdb.rating('tt0944947') is None  # first ask starts the download, never waits for it
    _wait_for_imdb()
    assert imdb.rating('tt0944947') == 9.2 and imdb.rating(' tt0133093 ') == 8.7
    assert imdb.rating('tt0000001') is None and imdb.rating('nm0000206') is None and imdb.rating(None) is None
    imdb.rating('tt0944947')
    assert imdb_fake.calls == 1  # a fresh table is not downloaded again


def test_imdb_bad_download_keeps_the_old_table_and_waits_before_retrying(imdb_fake):
    assert imdb.refresh() == 2
    imdb_fake.body = 'tconst\taverageRating\tnumVotes\n'
    with pytest.raises(ValueError):
        imdb.refresh()  # truncated: the old table stays
    assert imdb.rating('tt0944947') == 9.2 and not imdb.path().with_suffix('.tmp').exists()

    imdb.path().unlink()
    imdb_fake.status = 503
    assert imdb.rating('tt0944947') is None
    _wait_for_imdb()
    calls = imdb_fake.calls
    assert imdb.rating('tt0944947') is None and imdb._worker is not None and not imdb._worker.is_alive()
    assert imdb_fake.calls == calls  # failed a moment ago: no new download yet


def test_imdb_is_off_by_switch(imdb_fake, monkeypatch):
    monkeypatch.setenv('BT_IMDB', '0')
    imdb.refresh()
    assert imdb.rating('tt0944947') is None


def test_shows_get_their_imdb_score_from_the_dataset(fake, imdb_fake):
    imdb.refresh()
    with TestClient(app) as c:
        c.put('/api/jellyfin/seerr/config', json={'url': 'seerr.lan:5055', 'api_key': KEY})
        tv = c.get('/api/jellyfin/seerr/title/tv/1399').json()['external_ratings']
        assert tv['rt_critics'] == 89 and tv['imdb'] == 9.2 and tv['imdb_url'] == 'https://www.imdb.com/title/tt0944947/'
        # Seerr's own IMDb score for a film wins over the dataset's.
        assert c.get('/api/jellyfin/seerr/title/movie/603').json()['external_ratings'] == MATRIX_RATINGS
    assert seerr.external_ratings('tv', 1399, 'tt0944947')['imdb'] == 9.2
    assert seerr.external_ratings('tv', 1399, 'tt9999999')['imdb'] is None


def test_library_title_gets_imdb_without_seerr(fake, imdb_fake, monkeypatch):
    from bt.jellyfin import client as jf
    from test_jellyfin import FakeJellyfin, MOVIE, StreamingMock, _setup
    imdb.refresh()
    movie = FakeJellyfin.movie
    monkeypatch.setattr(FakeJellyfin, 'movie', staticmethod(
        lambda *a, **k: {**movie(*a, **k), 'ProviderIds': {'Tmdb': '603', 'Imdb': 'tt0133093'}}))
    jfake = FakeJellyfin()
    monkeypatch.setattr(jf, 'transport', httpx.MockTransport(jfake))
    monkeypatch.setattr(jf, 'async_transport', StreamingMock(jfake))
    jf._aclients.clear()
    drop_kv(jf.CONFIG_KEY)
    try:
        with TestClient(app) as c:
            _setup(c)
            d = c.get(f'/api/jellyfin/items/{MOVIE}').json()
            assert d['external_ratings'] == {**{k: None for k in MATRIX_RATINGS}, 'imdb': 8.7,
                                             'imdb_url': 'https://www.imdb.com/title/tt0133093/'}
            assert fake.calls == []  # Seerr is not set up and was never asked
    finally:
        jf._aclients.clear()
        drop_kv(jf.CONFIG_KEY)
