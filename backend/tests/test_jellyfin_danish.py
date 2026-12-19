"""Danish display (profile prefs.locale = 'da-DK'): Medierådet ratings and Danish TMDB text in The Marquee."""
import httpx
from fastapi.testclient import TestClient

from bt.db import save_setting
from bt.jellyfin import client as jf
from bt.jellyfin import locale as loc
from bt.jellyfin import seerr
from bt.main import app

from test_jellyfin import MOVIE, _setup
from test_jellyfin import fake  # noqa: F401  (fixture)
from test_jellyseerr import KEY, FakeSeerr


def test_dk_labels_and_estimates():
    assert jf.rating_age('DK-A') == 0 and jf.rating_age('DK-7') == 7 and jf.rating_age('DK-15') == 15
    assert loc.dk_rating('DK-A') == {'label': 'A', 'estimated': False}
    assert loc.dk_rating('DK-11') == {'label': '11', 'estimated': False}
    # Other countries' ratings are only an estimate, rounded up to the next Danish step by minimum age.
    assert loc.dk_rating('G') == {'label': 'A', 'estimated': True}
    assert loc.dk_rating('PG') == {'label': '11', 'estimated': True}
    assert loc.dk_rating('PG-13') == {'label': '15', 'estimated': True}
    assert loc.dk_rating('R') == {'label': '15', 'estimated': True}
    assert loc.dk_rating('FSK-12') == {'label': '15', 'estimated': True}
    assert loc.dk_rating('7') == {'label': '7', 'estimated': True}  # a bare number is not known to be Danish
    assert loc.dk_rating('TV-Y7') == {'label': '7', 'estimated': True}
    assert loc.dk_rating('NR') is None and loc.dk_rating(None) is None


class DanishSeerr(FakeSeerr):
    """TMDB through Jellyseerr: Danish text only when asked with language=da."""
    def __call__(self, req: httpx.Request) -> httpx.Response:
        p, lang = req.url.path.removeprefix('/api/v1'), req.url.params.get('language')
        if req.headers.get('x-api-key') == KEY and p == '/movie/603':
            body = {'id': 603, 'title': 'The Matrix', 'overview': 'Neo wakes up.', 'tagline': 'Free your mind.',
                    'genres': [{'name': 'Action'}],
                    'releases': {'results': [{'iso_3166_1': 'US', 'release_dates': [{'certification': 'R'}]},
                                             {'iso_3166_1': 'DK', 'release_dates': [{'certification': ''},
                                                                                    {'certification': '15'}]}]}}
            if lang == 'da':
                body.update(title='Matrix', overview='Neo vågner.', tagline='', genres=[{'name': 'Action'}, {'name': 'Eventyr'}])
            self.calls.append(req)
            return httpx.Response(200, json=body)
        if req.headers.get('x-api-key') == KEY and p == '/tv/1399' and lang == 'da':
            self.calls.append(req)
            return httpx.Response(200, json={'id': 1399, 'name': 'Game of Thrones', 'overview': '',
                                             'contentRatings': {'results': [{'iso_3166_1': 'US', 'rating': 'TV-MA'}]}})
        if req.headers.get('x-api-key') == KEY and p == '/person/6384' and lang == 'da':
            self.calls.append(req)
            return httpx.Response(200, json={'id': 6384, 'name': 'Keanu Reeves', 'biography': ''})
        return super().__call__(req)


def _danish(c, on=True):
    pid = c.get('/api/profiles').json()[0]['id']
    r = c.patch(f'/api/profiles/{pid}', json={'prefs': {'locale': 'da-DK'} if on else {}})
    assert r.status_code == 200, r.text


def _seerr(monkeypatch):
    f = DanishSeerr()
    monkeypatch.setattr(seerr, 'transport', httpx.MockTransport(f))
    save_setting(seerr.CONFIG_KEY, {'url': 'http://seerr.lan:5055', 'api_key': KEY})
    seerr.clear_cache()
    return f


def test_seerr_pages_ask_tmdb_in_danish_and_show_the_danish_certification(fake, monkeypatch):  # noqa: F811
    s = _seerr(monkeypatch)
    with TestClient(app) as c:
        en = c.get('/api/jellyfin/seerr/title/movie/603').json()
        assert en['title'] == 'The Matrix' and en['official_rating'] == 'R'
        assert en['dk_rating'] == {'label': '15', 'estimated': False}  # TMDB has Denmark's own rating
        assert 'language' not in s.calls[-1].url.params

        _danish(c)
        da = c.get('/api/jellyfin/seerr/title/movie/603').json()
        assert s.calls[-1].url.params['language'] == 'da'
        assert da['title'] == 'Matrix' and da['overview'] == 'Neo vågner.' and da['genres'] == ['Action', 'Eventyr']

        tv = c.get('/api/jellyfin/seerr/title/tv/1399').json()
        assert tv['dk_rating'] == {'label': '15', 'estimated': True}  # no DK rating: estimated from TV-MA
        person = c.get('/api/jellyfin/seerr/person/6384').json()
        assert person['biography'] == 'Actor.'  # no Danish biography: the English one stays

        c.get('/api/jellyfin/seerr/search', params={'q': 'matrix'})
        assert s.calls[-1].url.params['language'] == 'da'
        c.get('/api/jellyfin/seerr/discover/trending')
        assert s.calls[-1].url.params['language'] == 'da'
        _danish(c, on=False)


def test_library_title_page_gets_danish_text_and_rating(fake, monkeypatch):  # noqa: F811
    s = _seerr(monkeypatch)
    real = fake.movie

    def movie(position=0, detail=False):
        m = real(position, detail)
        if detail:
            m['ProviderIds'] = {'Tmdb': '603'}
        return m
    monkeypatch.setattr(fake, 'movie', movie)
    with TestClient(app) as c:
        _setup(c)
        en = c.get(f'/api/jellyfin/items/{MOVIE}').json()
        assert en['name'] == 'Film' and en['dk_rating'] == {'label': '15', 'estimated': True}  # PG-13, rounded up
        assert not [r for r in s.calls if r.url.path.endswith('/movie/603')]  # default profiles never ask TMDB

        _danish(c)
        da = c.get(f'/api/jellyfin/items/{MOVIE}').json()
        assert da['name'] == 'Matrix' and da['library_name'] == 'Film' and da['overview'] == 'Neo vågner.'
        assert da['tagline'] == 'A quiet mystery'  # no Danish tagline: the library's stays
        assert da['genres'] == ['Action', 'Eventyr'] and da['localized'] == 'da'
        assert da['official_rating'] == 'PG-13' and da['dk_rating'] == {'label': '15', 'estimated': False}

        # Jellyseerr down: the page still opens in the library's language.
        monkeypatch.setattr(seerr, 'transport', httpx.MockTransport(lambda r: httpx.Response(500)))
        seerr.clear_cache()
        assert c.get(f'/api/jellyfin/items/{MOVIE}').json()['name'] == 'Film'
        _danish(c, on=False)
