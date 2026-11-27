import base from './Api'

export default {
  info(id: any, tips = {}) {
    return base.post('/job/info', { id }, tips)
  },
  list(params: any = {}, tips = {}) {
    return base.post('/job/list', params, tips)
  },
  controlList(params: any = {}, tips = {}) {
    return base.post('/job/control/list', params, tips)
  },
  delete(ids: any, tips = {}) {
    return base.post('/job/delete', { ids }, tips)
  },
  config(tips = {}) {
    return base.post('/job/config', {}, tips)
  },
  run(data: any, tips = {}) {
    return base.post('/job/run', data, tips)
  },
  cancel(data: any, tips = {}) {
    return base.post('/job/cancel', data, tips)
  },
  stop(data: any, tips = {}) {
    return base.post('/job/stop', data, tips)
  },
  restart(data: any, tips = {}) {
    return base.post('/job/restart', data, tips)
  },
  restore(data: any, tips = {}) {
    return base.post('/job/restore', data, tips)
  },
  sync(data: any, tips = {}) {
    return base.post('/job/sync', data, tips)
  },
  logs(data: any, tips = {}) {
    return base.post('/job/log', data, tips)
  },
}
