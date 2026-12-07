import base from './Api'

export default {
  info (id: any, tips = {}) {
    return base.get('/skill/info', { id }, tips)
  },
  list (param: any, tips = {}) {
    return base.post('/skill/list', param, tips)
  },
  delete (ids: any, tips = {}) {
    return base.post('/skill/delete', { ids }, tips)
  },
  config (tips = {}) {
    return base.post('/skill/config', {}, tips)
  },
  save (param: any, tips = {}) {
    return base.post('/skill/save', param, tips)
  },
  sharedList (tips = {}) {
    return base.post('/skillShared/list', {}, tips)
  },
  sharedInstall (skillId: any, versionId: any = null, tips = {}) {
    return base.post('/skillShared/install', { skillId, versionId }, tips)
  },
  sharedVersions (skillId: any, tips = {}) {
    return base.post('/skillShared/versions', { skillId }, tips)
  },
  sharedRemove (ids: any, tips = {}) {
    return base.post('/skillShared/remove', { ids }, tips)
  },
}
