import { BaseSideService } from '@zeppos/zml/base-side'

function getConfig() {
  const rawUrl = (settings.settingsStorage.getItem('ha_url') || '').trim().replace(/\/+$/, '')
  const token = (settings.settingsStorage.getItem('ha_token') || '').trim()
  const filterRaw = (settings.settingsStorage.getItem('ha_filter') || '').trim()
  const filterList = filterRaw
    ? filterRaw
        .split(/[\n,]+/)
        .map((s) => s.trim())
        .filter(Boolean)
    : []
  return { url: rawUrl, token, filterList }
}

AppSideService(
  BaseSideService({
    onInit() {},

    async onRequest(req, res) {
      const { url, token, filterList } = getConfig()
      if (!url || !token) {
        res(null, { ok: false, err: '請先設定 HA 網址與 Token' })
        return
      }

      const headers = {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/json'
      }

      try {
        if (req.method === 'HA_GET_LIGHTS') {
          const resp = await fetch({
            url: `${url}/api/states`,
            method: 'GET',
            headers
          })
          if (resp.status < 200 || resp.status >= 300 || !resp.status) {
            res(null, { ok: false, err: 'HA HTTP ' + resp.status })
            return
          }
          const states = typeof resp.body === 'string' ? JSON.parse(resp.body) : resp.body
          if (!Array.isArray(states)) {
            res(null, { ok: false, err: `HA 回應異常 (${resp.status})` })
            return
          }
          const lights = states
            .filter((st) => st && typeof st.entity_id === 'string' && st.entity_id.startsWith('light.'))
            .filter((st) => filterList.length === 0 || filterList.includes(st.entity_id))
            .slice(0, 24)
            .map((st) => ({
              id: st.entity_id,
              n: (st.attributes && st.attributes.friendly_name) || st.entity_id.replace('light.', ''),
              on: st.state === 'on'
            }))
          res(null, { ok: true, lights })
          return
        }

        if (req.method === 'HA_TOGGLE_LIGHT') {
          const entityId = req.params && req.params.entity_id
          if (typeof entityId !== 'string' || !entityId.startsWith('light.') || (filterList.length && !filterList.includes(entityId))) {
            res(null, { ok: false, err: '缺少 entity_id' })
            return
          }
          const target = req.params.target_on
          const service = typeof target === 'boolean' ? (target ? 'turn_on' : 'turn_off') : 'toggle'
          const resp = await fetch({
            url: `${url}/api/services/light/${service}`,
            method: 'POST',
            headers,
            body: JSON.stringify({ entity_id: entityId })
          })
          if (!resp.status || resp.status < 200 || resp.status >= 300) {
            res(null, { ok: false, err: 'HA HTTP ' + resp.status })
            return
          }
          const changed = typeof resp.body === 'string' ? JSON.parse(resp.body) : resp.body
          const matched = Array.isArray(changed) && changed.find((c) => c && c.entity_id === entityId)
          const newOn = matched ? matched.state === 'on' : target
          if (!Array.isArray(changed) || typeof newOn !== 'boolean') {
            res(null, { ok: false, err: '無法確認開關狀態' })
            return
          }
          res(null, { ok: true, id: entityId, on: newOn })
          return
        }

        res(null, { ok: false, err: '未知指令' })
      } catch (e) {
        res(null, { ok: false, err: '無法連線至 Home Assistant' })
      }
    },

    onRun() {},
    onDestroy() {}
  })
)
