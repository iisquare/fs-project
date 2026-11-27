import api from '@/core/Api'

export default {
  get (url: string, params = {}, tips = {}, config = {}) {
    return api.get('/cron' + url, params, tips, config)
  },
  post (url: string, data = {}, tips = {}, config = {}) {
    return api.post('/cron' + url, data, tips, config)
  },
  nodeStats (param: any = {}, tips = {}) {
    return this.get('/node/stats', param, tips)
  },
  nodeStandby (param: any, tips = {}) {
    return this.get('/node/standby', param, tips)
  },
  nodeRestart (param: any, tips = {}) {
    return this.get('/node/restart', param, tips)
  },
  nodeShutdown (param: any, tips = {}) {
    return this.get('/node/shutdown', param, tips)
  },
  jobList (param: any, tips = {}) {
    return this.post('/job/list', param, tips)
  },
  jobSave (param: any, tips = {}) {
    return this.post('/job/save', param, tips)
  },
  jobCommand (param: any, tips = {}) {
    return this.post('/job/command', param, tips)
  },
  triggerList (param: any, tips = {}) {
    return this.post('/trigger/list', param, tips)
  },
  triggerSave (param: any, tips = {}) {
    return this.post('/trigger/save', param, tips)
  },
  triggerCommand (param: any, tips = {}) {
    return this.post('/trigger/command', param, tips)
  },
  rpcJobList (param: any, tips = {}) {
    return this.post('/rpcJob/list', param, tips)
  },
  rpcJobInfo (param: any, tips = {}) {
    return this.post('/rpcJob/info', param, tips)
  },
  rpcJobSave (param: any, tips = {}) {
    return this.post('/rpcJob/save', param, tips)
  },
  rpcJobTrigger (param: any, tips = {}) {
    return this.post('/rpcJob/trigger', param, tips)
  },
  rpcJobCommand (param: any, tips = {}) {
    return this.post('/rpcJob/command', param, tips)
  },
  rpcJobDelete (jobs: any, tips = {}) {
    return this.post('/rpcJob/delete', { jobs }, tips)
  },
  flowInfo (param: any, tips = {}) {
    return this.post('/flow/info', param, tips)
  },
  flowList (param: any, tips = {}) {
    return this.post('/flow/list', param, tips)
  },
  flowSave (param: any, tips = {}) {
    return this.post('/flow/save', param, tips)
  },
  flowDelete (param: any, tips = {}) {
    return this.post('/flow/delete', param, tips)
  },
  flowConfig (tips = {}) {
    return this.post('/flow/config', {}, tips)
  },
  flowLogList (param: any, tips = {}) {
    return this.post('/flowLog/list', param, tips)
  },
  flowLogConfig (tips = {}) {
    return this.post('/flowLog/config', {}, tips)
  },
  flowLogStages (param: any, tips = {}) {
    return this.post('/flowLog/stages', param, tips)
  },
  rpcLogInfo (param: any, tips = {}) {
    return this.post('/rpcLog/info', param, tips)
  },
  rpcLogList (param: any, tips = {}) {
    return this.post('/rpcLog/list', param, tips)
  },
  rpcLogDelete (ids: any, tips = {}) {
    return this.post('/rpcLog/delete', { ids }, tips)
  },
  rpcLogConfig (tips = {}) {
    return this.post('/rpcLog/config', {}, tips)
  }
}
